#!/usr/bin/env python3
"""Offline evaluation of Saynudge's spoken "nudge" stop on a synthetic corpus.

Replays every clip of .cache/corpus (made by make_corpus.py) through the bundled sherpa-onnx
keyword spotter exactly the way the app streams it, then through a line-by-line port of the
app's NudgeStopDecider, and reports:

  recall      share of positive clips where the spotter fires on the final "nudge"
  stop        share of positive clips that end in a correct STOP (spotter hit + decider)
  early       share of positive clips stopped too early, on a word inside the reminder
  FT/h        raw spotter hits per hour of negative audio (before the decider)
  FS/h        false STOPs per hour of negative audio (after the decider)
  FS%         share of negative clips that end in a false STOP
  lat p50/p90 spotter hit time minus the end of the spoken "nudge" (STOP adds the 700 ms window)

App behaviour mirrored here (see app/src/main/java/.../ai and .../domain):
  * KeywordSpotterConfig: keywordsScore 1.0, keywordsThreshold 0.25, numTrailingBlanks 2,
    maxActivePaths 4, 1 thread, 80-dim fbank at 16 kHz
  * 512-sample int16 chunks scaled by 1/32768, decode while ready, reset the stream after a hit,
    the hit is time-stamped with the chunk's end
  * NudgeStopDecider: ignore hits < 800 ms, adaptive noise-floor threshold (10th percentile over
    last 3 s + 10 dB, clamped to 0.00316..0.06 RMS) capped at 8 dB below the 5th loudest frame in
    the 1.2 s before the hit, discard a hit if >= 250 ms of speech follows within 700 ms, STOP
    once audio past the window has been seen

Results are cached per (config, condition, corpus, model) under .cache/results/.
"""
from __future__ import annotations

import argparse
import concurrent.futures as cf
import hashlib
import json
import math
import os
import sys
import tempfile
import zlib
from dataclasses import dataclass, field, replace
from pathlib import Path

import numpy as np
import soundfile as sf

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[1]
KWS_DIR = REPO / "app" / "src" / "main" / "assets" / "kws"
CACHE = HERE / ".cache"
CORPUS = CACHE / "corpus"
RESULTS = CACHE / "results"
SR = 16_000
CHUNK = 512
SPEECH_DBFS = -26.0  # must match make_corpus.py

# A spotter hit counts as "the final nudge" when it lands in this window around the end of the
# last spoken word. The spotter reports after the word ends, so early hits are inside the sentence.
POS_WINDOW_BEFORE_S = 0.3
POS_WINDOW_AFTER_S = 1.3

# Spoken forms the spotter can listen for, as exact bpe.model token sequences.
TOKENS = {
    "nudge": "▁ N U D GE",
    "notch": "▁NOT CH",
    "nodge": "▁NO D GE",
    "nadge": "▁NA D GE",
    "nedge": "▁NE D GE",
}


@dataclass(frozen=True)
class Line:
    word: str
    boost: float
    threshold: float

    def render(self, tag: str | None = None) -> str:
        return f"{TOKENS[self.word]} :{self.boost} #{self.threshold} @{tag or self.word.upper()}"


@dataclass(frozen=True)
class Config:
    name: str
    lines: tuple[Line, ...]
    keywords_score: float = 1.0
    keywords_threshold: float = 0.25
    num_trailing_blanks: int = 1
    # Decider parameters (NudgeStopDecider defaults).
    confirm_ms: int = 700
    resume_ms: int = 250
    rms_threshold: float = 0.015

    def keywords(self) -> str:
        # Each line gets its own tag so hits can be attributed to a variant.
        return "/".join(line.render() for line in self.lines)

    def app_file_content(self) -> str:
        return "\n".join(line.render("NUDGE") for line in self.lines)

    def key(self, condition: str, use_file: bool = False) -> str:
        spotter = (self.keywords(), self.keywords_score, self.keywords_threshold, self.num_trailing_blanks)
        decider = (self.confirm_ms, self.resume_ms, self.rms_threshold)
        fp = _inputs_fingerprint(use_file=use_file)
        return hashlib.sha1(repr((spotter, decider, condition, use_file, fp, 5)).encode()).hexdigest()[:16]


# Mirrors NudgeKeywordModel.KEYWORD_VARIANTS and NUM_TRAILING_BLANKS.
APP = Config(
    "app (main)",
    (
        Line("nudge", 4.0, 0.02),
    ),
    num_trailing_blanks=2,
)

# name -> (noise type, SNR dB or None, speech gain dB)
CONDITIONS = {
    "clean": (None, None, 0.0),
    "white20": ("white", 20, 0.0),
    "white10": ("white", 10, 0.0),
    "white5": ("white", 5, 0.0),
    "pink20": ("pink", 20, 0.0),
    "pink10": ("pink", 10, 0.0),
    "pink5": ("pink", 5, 0.0),
    "babble15": ("babble", 15, 0.0),
    "babble10": ("babble", 10, 0.0),
    "babble5": ("babble", 5, 0.0),
    "quiet": (None, None, -20.0),
    "quiet_pink20": ("pink", 20, -20.0),
}


# ---------------------------------------------------------------- decider (port of the Kotlin)
class StopDecider:
    """Line-by-line port of domain/NudgeStopDecider.kt (timestamps = ms at frame end)."""

    IGNORE_INITIAL_MS = 800
    HISTORY_MS = 5000
    FIRST_FRAME_MAX_DURATION_MS = 32
    FLOOR_WINDOW_MS = 3000
    FLOOR_MIN_MS = 1000
    FLOOR_PERCENTILE = 0.10
    SPEECH_MARGIN_DB = 10.0
    KEYWORD_LEVEL_WINDOW_MS = 1200
    KEYWORD_LEVEL_TOP_RANK = 5
    KEYWORD_SPEECH_MARGIN_DB = 8.0
    MIN_SPEECH_RMS = 0.00316
    MAX_SPEECH_RMS = 0.06
    SILENCE_DB = -120.0

    def __init__(self, confirm_ms=700, resume_ms=250, rms_threshold=0.015):
        self.confirm_ms, self.resume_ms = confirm_ms, resume_ms
        self.default_threshold_db = self._to_db(rms_threshold)
        self.min_speech_db = self._to_db(self.MIN_SPEECH_RMS)
        self.max_speech_db = self._to_db(self.MAX_SPEECH_RMS)
        self.history: list[tuple[int, int, float]] = []  # (end_ms, duration_ms, level_db)
        self.has_seen_frame = False
        self.last_end = 0
        self.pending: int | None = None
        self.pending_threshold_db: float | None = None
        self.stopped = False
        self.stop_hit_ms: int | None = None

    def _to_db(self, rms: float) -> float:
        if not math.isfinite(rms) or rms <= 0.0:
            return self.SILENCE_DB
        return max(20.0 * math.log10(rms), self.SILENCE_DB)

    def _clamp(self, val: float, lo: float, hi: float) -> float:
        return max(lo, min(hi, val))

    def _floor_threshold_db(self, reference_ms: int) -> float:
        window_start = reference_ms - self.FLOOR_WINDOW_MS
        levels = []
        covered_ms = 0
        for e, d, db in self.history:
            if e <= window_start or e > reference_ms:
                continue
            if db <= self.SILENCE_DB:
                continue
            levels.append(db)
            covered_ms += d
        if not levels or covered_ms < self.FLOOR_MIN_MS:
            return self.default_threshold_db
        levels.sort()
        floor_db = levels[int((len(levels) - 1) * self.FLOOR_PERCENTILE)]
        return self._clamp(floor_db + self.SPEECH_MARGIN_DB, self.min_speech_db, self.max_speech_db)

    def _keyword_level_db(self, hit_ms: int) -> float | None:
        window_start = hit_ms - self.KEYWORD_LEVEL_WINDOW_MS
        levels = [db for (e, _, db) in self.history if window_start < e <= hit_ms and db > self.SILENCE_DB]
        if not levels:
            return None
        levels.sort()
        return levels[max(0, len(levels) - self.KEYWORD_LEVEL_TOP_RANK)]

    def _threshold_for_hit_db(self, hit_ms: int) -> float:
        floor_thr = self._floor_threshold_db(hit_ms)
        kw_level = self._keyword_level_db(hit_ms)
        if kw_level is None:
            return floor_thr
        kw_cap = self._clamp(kw_level - self.KEYWORD_SPEECH_MARGIN_DB, self.min_speech_db, self.max_speech_db)
        return min(floor_thr, kw_cap)

    def on_frame(self, t_ms: int, rms: float) -> bool:
        if self.stopped:
            return False
        if self.has_seen_frame:
            dur = max(t_ms - self.last_end, 0)
        else:
            dur = max(0, min(t_ms, self.FIRST_FRAME_MAX_DURATION_MS))
        self.has_seen_frame = True
        self.last_end = max(self.last_end, t_ms)
        self.history.append((t_ms, dur, self._to_db(rms)))
        while self.history and self.history[0][0] < self.last_end - self.HISTORY_MS:
            self.history.pop(0)
        return self._evaluate()

    def on_hit(self, t_ms: int) -> bool:
        if self.stopped or t_ms < self.IGNORE_INITIAL_MS:
            return False
        self.pending = t_ms
        self.pending_threshold_db = self._threshold_for_hit_db(t_ms)
        return self._evaluate()

    def _evaluate(self) -> bool:
        hit = self.pending
        if hit is None:
            return False
        thr_db = self.pending_threshold_db if self.pending_threshold_db is not None else self._threshold_for_hit_db(hit)
        end = hit + self.confirm_ms
        speech = sum(d for (e, d, db) in self.history if hit < e <= end and db >= thr_db)
        if speech >= self.resume_ms:
            self.pending = None
            self.pending_threshold_db = None
            return False
        if self.last_end >= end:
            self.pending = None
            self.pending_threshold_db = None
            self.stopped = True
            self.stop_hit_ms = hit
            return True
        return False


# ---------------------------------------------------------------- audio
def pink(n: int, rng: np.random.Generator) -> np.ndarray:
    spec = np.fft.rfft(rng.standard_normal(n))
    f = np.arange(len(spec))
    f[0] = 1
    x = np.fft.irfft(spec / np.sqrt(f), n)
    return x / np.sqrt(np.mean(x**2))


_babble: np.ndarray | None = None


def babble(n: int, rng: np.random.Generator) -> np.ndarray:
    global _babble
    if _babble is None:
        b, _ = sf.read(CORPUS / "babble.wav", dtype="float32")
        _babble = b / np.sqrt(np.mean(b**2))
    start = int(rng.integers(0, len(_babble) - n)) if len(_babble) > n else 0
    seg = np.resize(_babble[start:], n)
    return seg / np.sqrt(np.mean(seg**2))


def render(clip_id: str, condition: str) -> np.ndarray:
    """Clean clip plus the condition's noise, quantised to int16 like AudioRecord output."""
    x, _ = sf.read(CORPUS / "clean" / f"{clip_id}.wav", dtype="float32")
    noise_type, snr, gain_db = CONDITIONS[condition]
    x = x * 10 ** (gain_db / 20)
    if noise_type:
        rng = np.random.default_rng(zlib.crc32(f"{clip_id}|{condition}".encode()))
        noise = {"white": lambda n, r: r.standard_normal(n), "pink": pink, "babble": babble}[noise_type](len(x), rng)
        speech_rms = 10 ** ((SPEECH_DBFS + gain_db) / 20)
        x = x + noise * speech_rms / 10 ** (snr / 20)
    return np.clip(np.round(x * 32768), -32768, 32767).astype(np.int16)


# ---------------------------------------------------------------- spotter
_spotters: dict = {}
_fp_cache: dict[bool, str] = {}


def _inputs_fingerprint(use_file: bool = False) -> str:
    if use_file not in _fp_cache:
        h = hashlib.sha1()
        manifest_path = CORPUS / "manifest.jsonl"
        if manifest_path.exists():
            h.update(manifest_path.read_bytes())
        for name in (
            "encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx",
            "decoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx",
            "joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx",
            "tokens.txt",
        ):
            p = KWS_DIR / name
            if p.exists():
                st = p.stat()
                h.update(f"{name}:{st.st_size}:{int(st.st_mtime)}".encode())
        if use_file:
            kw_file = KWS_DIR / "nudge_keywords.txt"
            if kw_file.exists():
                h.update(kw_file.read_bytes())
        _fp_cache[use_file] = h.hexdigest()[:12]
    return _fp_cache[use_file]


def spotter(cfg: Config, use_file: bool = False):
    import sherpa_onnx

    if use_file:
        kw_path = KWS_DIR / "nudge_keywords.txt"
        k = ("file", str(kw_path), cfg.keywords_score, cfg.keywords_threshold, cfg.num_trailing_blanks)
    else:
        kw_text = "\n".join(line.render() for line in cfg.lines) + "\n"
        kw_hash = hashlib.sha1(kw_text.encode()).hexdigest()[:12]
        kw_dir = CACHE / "keywords"
        kw_dir.mkdir(parents=True, exist_ok=True)
        kw_path = kw_dir / f"{kw_hash}.txt"
        if not kw_path.exists():
            fd, tmp_name = tempfile.mkstemp(dir=kw_dir, prefix=f".{kw_hash}.", suffix=".tmp")
            try:
                with os.fdopen(fd, "w", encoding="utf-8") as f:
                    f.write(kw_text)
                os.replace(tmp_name, kw_path)
            except Exception:
                if os.path.exists(tmp_name):
                    os.unlink(tmp_name)
                raise
        k = (kw_hash, cfg.keywords_score, cfg.keywords_threshold, cfg.num_trailing_blanks)
    if k not in _spotters:
        _spotters[k] = sherpa_onnx.KeywordSpotter(
            tokens=str(KWS_DIR / "tokens.txt"),
            encoder=str(KWS_DIR / "encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx"),
            decoder=str(KWS_DIR / "decoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx"),
            joiner=str(KWS_DIR / "joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx"),
            keywords_file=str(kw_path),
            num_threads=1,
            sample_rate=SR,
            feature_dim=80,
            max_active_paths=4,
            keywords_score=cfg.keywords_score,
            keywords_threshold=cfg.keywords_threshold,
            num_trailing_blanks=cfg.num_trailing_blanks,
            provider="cpu",
        )
    return _spotters[k]


def run_clip(cfg: Config, clip_id: str, condition: str, use_file: bool = False) -> dict:
    """Streams one clip like NudgeKeywordSession and returns hits plus the decider outcome."""
    pcm = render(clip_id, condition)
    kws = spotter(cfg, use_file=use_file)
    stream = kws.create_stream()
    decider = StopDecider(cfg.confirm_ms, cfg.resume_ms, cfg.rms_threshold)
    hits, stop_ms = [], None
    total = 0
    for i in range(0, len(pcm), CHUNK):
        chunk = pcm[i : i + CHUNK]
        total += len(chunk)
        end_ms = total * 1000 // SR
        rms = float(np.sqrt(np.mean(chunk.astype(np.float64) ** 2)) / 32768.0)
        if decider.on_frame(end_ms, rms):
            stop_ms = end_ms
            break
        stream.accept_waveform(SR, chunk.astype(np.float32) / 32768.0)
        detected = None
        while kws.is_ready(stream):
            kws.decode_stream(stream)
            r = kws.get_result(stream)
            if r:
                detected = r
                kws.reset_stream(stream)
        if detected:
            hits.append((end_ms, detected))
            if decider.on_hit(end_ms):
                stop_ms = end_ms
                break
    return {"hits": hits, "stop_ms": stop_ms, "stop_hit_ms": decider.stop_hit_ms}


def _batch(args) -> list[dict]:
    cfg, condition, ids, use_file = args
    return [run_clip(cfg, cid, condition, use_file) for cid in ids]


def load_manifest() -> list[dict]:
    with open(CORPUS / "manifest.jsonl") as f:
        return [json.loads(line) for line in f]


def evaluate(cfg: Config, conditions: list[str], manifest: list[dict], pool, use_file: bool = False) -> dict:
    """Returns {condition: {clip_id: result}}, computing missing (config, condition) pairs."""
    RESULTS.mkdir(parents=True, exist_ok=True)
    out, todo = {}, []
    for cond in conditions:
        path = RESULTS / f"{cfg.key(cond, use_file=use_file)}{'-file' if use_file else ''}.json"
        if path.exists():
            out[cond] = json.loads(path.read_text())
        else:
            todo.append((cond, path))
    if todo:
        ids = [c["id"] for c in manifest]
        step = 24
        futures = {}
        for cond, path in todo:
            futures[cond] = [pool.submit(_batch, (cfg, cond, ids[i : i + step], use_file)) for i in range(0, len(ids), step)]
        for cond, path in todo:
            res = [r for f in futures[cond] for r in f.result()]
            out[cond] = dict(zip(ids, res))
            path.write_text(json.dumps(out[cond]))
    return out


# ---------------------------------------------------------------- metrics
@dataclass
class Metrics:
    n_pos: int = 0
    recall: int = 0
    stop: int = 0
    early: int = 0
    n_neg: int = 0
    neg_hours: float = 0.0
    neg_hits: int = 0
    neg_stops: int = 0
    lat: list = field(default_factory=list)
    hits_by_tag: dict = field(default_factory=dict)
    stops_by_group: dict = field(default_factory=dict)

    def row(self) -> dict:
        lat = sorted(self.lat)
        p = lambda q: f"{lat[min(len(lat) - 1, int(q * len(lat)))]:.0f}" if lat else "-"
        return {
            "recall": f"{100 * self.recall / max(self.n_pos, 1):.1f}%",
            "stop": f"{100 * self.stop / max(self.n_pos, 1):.1f}%",
            "early": f"{100 * self.early / max(self.n_pos, 1):.1f}%",
            "FT/h": f"{self.neg_hits / max(self.neg_hours, 1e-9):.1f}",
            "FS/h": f"{self.neg_stops / max(self.neg_hours, 1e-9):.1f}",
            "FS%": f"{100 * self.neg_stops / max(self.n_neg, 1):.1f}%",
            "lat p50/p90 ms": f"{p(0.5)}/{p(0.9)}",
        }


def score(results: dict, manifest: list[dict], split: str | None = None, conditions: list[str] | None = None) -> Metrics:
    m = Metrics()
    clips = [c for c in manifest if split in (None, "all", c["split"])]
    for cond, per_clip in results.items():
        if conditions and cond not in conditions:
            continue
        for c in clips:
            r = per_clip[c["id"]]
            end_ms = c["speech_end_s"] * 1000
            for _, tag in r["hits"]:
                m.hits_by_tag[(c["kind"], tag)] = m.hits_by_tag.get((c["kind"], tag), 0) + 1
            if c["kind"] == "pos":
                m.n_pos += 1
                lo, hi = end_ms - POS_WINDOW_BEFORE_S * 1000, end_ms + POS_WINDOW_AFTER_S * 1000
                in_win = [t for t, _ in r["hits"] if lo <= t <= hi]
                if in_win:
                    m.recall += 1
                    m.lat.append(in_win[0] - end_ms)
                if r["stop_hit_ms"] is not None:
                    if r["stop_hit_ms"] >= lo:
                        m.stop += 1
                    else:
                        m.early += 1
            else:
                m.n_neg += 1
                m.neg_hours += c["duration_s"] / 3600
                m.neg_hits += len(r["hits"])
                if r["stop_hit_ms"] is not None:
                    m.neg_stops += 1
                    m.stops_by_group[c["group"]] = m.stops_by_group.get(c["group"], 0) + 1
    return m


def table(rows: list[tuple[str, dict]], first: str = "config") -> str:
    if not rows:
        return ""
    cols = list(rows[0][1].keys())
    out = [f"| {first} | " + " | ".join(cols) + " |", "|" + "---|" * (len(cols) + 1)]
    out += [f"| {name} | " + " | ".join(str(r[c]) for c in cols) + " |" for name, r in rows]
    return "\n".join(out)


# ---------------------------------------------------------------- sweeps
def with_lines(base: Config, name: str, **changes) -> Config:
    return replace(base, name=name, **changes)


def sweep_variants(base: Config) -> list[Config]:
    nudge, sa = base.lines[0], base.lines[1:]
    words = [line.word for line in sa]
    cfgs = [base, with_lines(base, "nudge only", lines=(nudge,))]
    for w in words:
        cfgs.append(with_lines(base, f"without {w}", lines=tuple(l for l in base.lines if l.word != w)))
    for w in words:
        cfgs.append(with_lines(base, f"nudge + {w}", lines=(nudge,) + tuple(l for l in sa if l.word == w)))
    s = sa[0] if sa else Line("notch", 3.0, 0.03)
    cfgs.append(with_lines(base, "plus nedge", lines=base.lines + (Line("nedge", s.boost, s.threshold),)))
    return cfgs


def sweep_nudge_line(base: Config) -> list[Config]:
    cfgs = []
    for boost in (2.0, 3.0, 4.0, 5.0, 6.0):
        for thr in (0.01, 0.02, 0.05, 0.1, 0.2):
            lines = (Line("nudge", boost, thr),) + base.lines[1:]
            cfgs.append(with_lines(base, f"nudge :{boost} #{thr}", lines=lines))
    return cfgs


def sweep_soundalikes(base: Config) -> list[Config]:
    if len(base.lines) <= 1:
        return []
    cfgs = []
    for boost in (2.0, 3.0, 4.0):
        for thr in (0.02, 0.03, 0.05, 0.1):
            lines = base.lines[:1] + tuple(Line(l.word, boost, thr) for l in base.lines[1:])
            cfgs.append(with_lines(base, f"soundalikes :{boost} #{thr}", lines=lines))
    return cfgs


def sweep_global(base: Config) -> list[Config]:
    cfgs = []
    for ntb in (1, 2, 3):
        cfgs.append(with_lines(base, f"numTrailingBlanks {ntb}", num_trailing_blanks=ntb))
    for thr in (0.1, 0.5):
        cfgs.append(with_lines(base, f"keywordsThreshold {thr}", keywords_threshold=thr))
    for score_ in (1.5, 2.0):
        cfgs.append(with_lines(base, f"keywordsScore {score_}", keywords_score=score_))
    return cfgs


SWEEPS = {
    "variants": sweep_variants,
    "nudge": sweep_nudge_line,
    "soundalikes": sweep_soundalikes,
    "global": sweep_global,
}


def parse_lines(spec: str) -> tuple[Line, ...]:
    """'nudge:4:0.02,notch:3:0.03' -> Lines."""
    out = []
    for part in spec.split(","):
        word, boost, thr = part.split(":")
        out.append(Line(word, float(boost), float(thr)))
    return tuple(out)


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("command", choices=["baseline", "check-file", "sweep", "compare"])
    ap.add_argument("--sweep", choices=list(SWEEPS), action="append", help="sweep stage(s); default all")
    ap.add_argument("--base", help="keyword lines of the sweep base, e.g. 'nudge:4:0.02,notch:3:0.03'")
    ap.add_argument("--base-ntb", type=int, default=None, help="numTrailingBlanks of the sweep base")
    ap.add_argument("--candidate", action="append", default=[], help="compare: NAME=LINES[@ntb], repeatable")
    ap.add_argument("--conditions", default=",".join(CONDITIONS), help="comma-separated condition names")
    ap.add_argument("--split", default=None, choices=["all", "dev", "test"], help="split to score (default: dev for sweep, all otherwise)")
    ap.add_argument("--workers", type=int, default=max(1, (os.cpu_count() or 2) - 2))
    args = ap.parse_args()
    if args.split is None:
        args.split = "dev" if args.command == "sweep" else "all"

    manifest = load_manifest()
    conditions = args.conditions.split(",")
    neg_h = sum(c["duration_s"] for c in manifest if c["kind"] == "neg" and args.split in ("all", c["split"])) / 3600
    n_pos = sum(c["kind"] == "pos" and args.split in ("all", c["split"]) for c in manifest)
    print(f"corpus: {len(manifest)} clips, {n_pos} positives/condition, "
          f"{neg_h * len(conditions):.2f} h negative audio over {len(conditions)} conditions, split={args.split}\n")

    with cf.ProcessPoolExecutor(args.workers) as pool:
        if args.command == "check-file":
            # The bundled app keywords file must behave identically to the generated config file.
            a = evaluate(APP, conditions, manifest, pool, use_file=True)
            b = evaluate(APP, conditions, manifest, pool)
            same = all(a[c][i]["hits"] == [[t, "NUDGE"] for t, _ in b[c][i]["hits"]] or
                       [h[0] for h in a[c][i]["hits"]] == [h[0] for h in b[c][i]["hits"]]
                       for c in conditions for i in a[c])
            print("bundled keywords file vs generated config file: " + ("identical hit times" if same else "DIFFERENT"))
            if not same:
                sys.exit(1)
            return

        if args.command == "baseline":
            res = evaluate(APP, conditions, manifest, pool)
            print("### Overall\n")
            print(table([(APP.name, score(res, manifest, args.split).row())]))
            print("\n### Per condition\n")
            print(table([(c, score(res, manifest, args.split, [c]).row()) for c in conditions], "condition"))
            m = score(res, manifest, args.split)
            print("\n### False stops by negative group\n")
            groups = sorted({c["group"] for c in manifest if c["kind"] == "neg"})
            print(table([(g, {"false stops": m.stops_by_group.get(g, 0)}) for g in groups], "group"))
            print("\n### Spotter hits by line\n")
            print(table([(f"{k} {t}", {"hits": v}) for (k, t), v in sorted(m.hits_by_tag.items())], "clip kind, line"))
            return

        if args.command == "compare":
            cfgs = [APP]
            for spec in args.candidate:
                name, rest = spec.split("=", 1)
                lines, _, ntb = rest.partition("@")
                cfgs.append(Config(name, parse_lines(lines), num_trailing_blanks=int(ntb or 1)))
            results = {cfg.name: evaluate(cfg, conditions, manifest, pool) for cfg in cfgs}
            for split in ("dev", "test", "all"):
                print(f"\n### split={split}\n")
                print(table([(cfg.name, score(results[cfg.name], manifest, split).row()) for cfg in cfgs]))
            for cfg in cfgs:
                print(f"\n### {cfg.name}: per condition (all splits)\n")
                print(table([(c, score(results[cfg.name], manifest, "all", [c]).row()) for c in conditions], "condition"))
                m = score(results[cfg.name], manifest, "all")
                print(f"\nfalse stops by group: {dict(sorted(m.stops_by_group.items()))}")
                print(f"hits by line: {dict(sorted((f'{k} {t}', v) for (k, t), v in m.hits_by_tag.items()))}")
                print(f"app keywords file:\n{cfg.app_file_content()}")
            return

        base = APP
        if args.base:
            ntb = args.base_ntb if args.base_ntb is not None else APP.num_trailing_blanks
            base = Config("base", parse_lines(args.base), num_trailing_blanks=ntb)
        elif args.base_ntb is not None:
            base = replace(APP, num_trailing_blanks=args.base_ntb)
        for stage in args.sweep or list(SWEEPS):
            cfgs = SWEEPS[stage](base)
            rows = []
            for cfg in cfgs:
                res = evaluate(cfg, conditions, manifest, pool)
                rows.append((cfg.name, score(res, manifest, args.split).row()))
            print(f"### Sweep: {stage} (base: {base.keywords()} ntb={base.num_trailing_blanks})\n")
            print(table(rows))
            print()


if __name__ == "__main__":
    main()
