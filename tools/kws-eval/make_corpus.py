#!/usr/bin/env python3
"""Synthesises the clean 16 kHz evaluation corpus for the "nudge" keyword spotter.

Speech comes from sherpa-onnx's own offline TTS with the multi-speaker Piper model
`vits-piper-en_US-libritts_r-medium` (904 LibriTTS-R speakers). This is synthetic speech, not
real recordings: it is cleaner and more regular than a person talking into a phone.

Output (all under .cache/, gitignored):
  corpus/clean/<id>.wav   int16 mono 16 kHz, speech normalised to SPEECH_DBFS
  corpus/babble.wav       60 s of overlapped speech from speakers/sentences not in the corpus
  corpus/manifest.jsonl   one JSON object per clip (see Clip fields below)

Noise is not baked in: evaluate.py mixes it on the fly with a fixed seed per clip/condition.
"""
from __future__ import annotations

import argparse
import concurrent.futures as cf
import json
import os
import random
from dataclasses import asdict, dataclass
from pathlib import Path

import numpy as np
import soundfile as sf
from scipy.signal import resample_poly

HERE = Path(__file__).resolve().parent
CACHE = HERE / ".cache"
TTS_DIR = CACHE / "vits-piper-en_US-libritts_r-medium"
SR = 16_000

# Active speech level of a normal voice close to a phone mic. The app's stop decider counts
# frames above -36.5 dBFS as speech, so this level is what makes its RMS rule meaningful.
SPEECH_DBFS = -26.0
LEAD_SILENCE_S = 0.9  # app ignores hits in the first 800 ms
POS_TRAIL_S = 1.5  # user stops talking after "nudge"; decider needs 700 ms of audio after the hit
NEG_TRAIL_S = 1.0  # user pauses, then taps stop
CONCAT_PAUSE_S = 0.4  # deliberate pause before "nudge" in the "pause" mode

# 20 speakers spread over the 904 LibriTTS-R ids. Even positions are "dev" (used to pick a
# setting), odd positions are "test" (held out, reported separately).
SPEAKERS = [3 + 45 * i for i in range(20)]
BABBLE_SPEAKERS = [25 + 45 * i for i in range(8)]
SPEEDS = [0.85, 1.0, 1.2]

REMINDERS = [
    "Call mom at six tomorrow",
    "Buy milk and eggs on the way home",
    "Pick up the dry cleaning on Friday",
    "Send the invoice to Sarah before noon",
    "Book a dentist appointment next week",
    "Water the plants this evening",
    "Renew my passport in March",
    "Pay the electricity bill on Monday",
    "Take the trash out tonight",
    "Email the landlord about the heater",
    "Buy a birthday present for Alex",
    "Check the train times for Saturday",
    "Return the library books by Thursday",
    "Schedule a call with the design team",
    "Order more printer paper",
    "Remind Tom about the football match",
    "Cancel the gym membership",
    "Prepare slides for the Monday meeting",
    "Charge the camera batteries",
    "Feed the cat at seven",
    "Move the car before eight in the morning",
    "Read chapter four before class",
    "Call the bank about my card",
    "Bring the umbrella tomorrow",
]

# Hard negatives: soundalikes and "nudge" followed by more speech. Grouped so the report can
# show which kind of phrase causes false stops.
HARD_NEGATIVES = {
    "nudge_mid": [
        "Nudge me at nine tomorrow about the report",
        "Can you nudge me at nine tomorrow",
        "Give Sam a nudge about the rent on Monday",
        "Nudge me again in an hour",
    ],
    "notch": [
        "Turn the heating up a notch higher",
        "Turn the volume a notch higher tonight",
        "Turn it up a notch",
        "Take it down a notch",
    ],
    "not_much": [
        "There is not much left in the fridge",
        "Not much to do today, just relax",
        "There is not much",
        "I did not do much",
    ],
    "knowledge": [
        "Share the knowledge base with the new team",
        "Test my knowledge of French verbs",
        "Expand my knowledge",
    ],
    "nudged": [
        "He nudged the door open with his foot",
        "I nudged him about the meeting yesterday",
        "I already nudged",
    ],
    "budget": [
        "Review the budget for next quarter",
        "Cut the travel budget by ten percent",
        "Update the budget",
    ],
    "judge": [
        "Ask the judge about the hearing date",
        "The judge will decide on Friday",
        "Ask the judge",
    ],
    "nancy": [
        "Call Nancy about the party",
        "Nancy needs the keys by noon",
        "Call Nancy",
    ],
    "other_soundalike": [
        "Don't budge",
        "Buy some fudge",
        "Wipe the smudge off the window",
        "Find my badge",
        "Pack the luggage tonight",
    ],
}

PLAIN_NEGATIVES = REMINDERS[:12]

BABBLE_SENTENCES = [
    "The weather was nicer than expected this afternoon.",
    "We should probably leave before the traffic gets bad.",
    "I think the meeting moved to the larger room upstairs.",
    "She said the package would arrive sometime next week.",
    "Let's grab lunch at the new place around the corner.",
    "The kids want pizza again for dinner tonight.",
    "My phone battery keeps dying in the cold.",
    "Did anyone see where I left the car keys?",
    "The concert starts at eight, so we have plenty of time.",
    "He finally fixed the leaking tap in the kitchen.",
]


@dataclass
class Clip:
    id: str
    kind: str  # "pos" or "neg"
    group: str  # positive mode (comma/nopause/pause) or negative group
    text: str
    speaker: int
    speed: float
    split: str  # "dev" or "test"
    duration_s: float
    speech_start_s: float
    speech_end_s: float  # end of the last spoken word ("nudge" for positives)


_tts = None


def tts():
    global _tts
    if _tts is None:
        import sherpa_onnx

        cfg = sherpa_onnx.OfflineTtsConfig(
            model=sherpa_onnx.OfflineTtsModelConfig(
                vits=sherpa_onnx.OfflineTtsVitsModelConfig(
                    model=str(TTS_DIR / "en_US-libritts_r-medium.onnx"),
                    tokens=str(TTS_DIR / "tokens.txt"),
                    data_dir=str(TTS_DIR / "espeak-ng-data"),
                ),
                num_threads=1,
            ),
            max_num_sentences=1,
        )
        _tts = sherpa_onnx.OfflineTts(cfg)
    return _tts


def synth(text: str, sid: int, speed: float) -> np.ndarray:
    """TTS at the model rate, resampled to 16 kHz and trimmed to the spoken part.

    sherpa-onnx 2.x wheels no longer bundle the espeak-ng frontend, so the text is turned into
    Piper's IPA phonemes with piper-phonemize (the same espeak-ng phonemizer Piper was trained
    with) and passed in as phoneme codepoints.
    """
    import piper_phonemize
    import sherpa_onnx

    cfg = sherpa_onnx.GenerationConfig()
    cfg.sid = sid
    cfg.speed = speed
    cfg.phoneme_codepoints = [[ord(c) for c in s] for s in piper_phonemize.phonemize_espeak(text, "en-us")]
    audio = tts().generate(text, cfg)
    if audio.sample_rate <= 0 or len(audio.samples) == 0:
        raise RuntimeError(f"TTS failed for {text!r} (speaker {sid})")
    x = np.asarray(audio.samples, dtype=np.float32)
    sr = audio.sample_rate
    if sr != SR:
        g = np.gcd(SR, sr)
        x = resample_poly(x, SR // g, sr // g).astype(np.float32)
    return trim(x)


def frame_rms(x: np.ndarray, n: int = 320) -> np.ndarray:
    m = len(x) // n
    if m == 0:
        return np.array([0.0])
    return np.sqrt(np.mean(x[: m * n].reshape(m, n) ** 2, axis=1) + 1e-12)


def trim(x: np.ndarray, rel_db: float = -40.0) -> np.ndarray:
    r = frame_rms(x)
    thr = r.max() * 10 ** (rel_db / 20)
    idx = np.nonzero(r > thr)[0]
    if len(idx) == 0:
        return x
    return x[idx[0] * 320 : (idx[-1] + 1) * 320]


def active_rms(x: np.ndarray) -> float:
    r = frame_rms(x)
    act = r[r > r.max() * 10 ** (-30 / 20)]
    return float(np.sqrt(np.mean(act**2)))


def silence(seconds: float) -> np.ndarray:
    return np.zeros(int(round(seconds * SR)), dtype=np.float32)


def build_clip(job: dict) -> tuple[Clip, np.ndarray]:
    kind, group, text = job["kind"], job["group"], job["text"]
    sid, speed = job["speaker"], job["speed"]
    if kind == "pos" and group == "pause":
        speech = np.concatenate([synth(text + ".", sid, speed), silence(CONCAT_PAUSE_S), synth("Nudge.", sid, speed)])
        spoken = f"{text}. ... Nudge."
    elif kind == "pos" and group == "comma":
        spoken = f"{text}, nudge."
        speech = synth(spoken, sid, speed)
    elif kind == "pos":
        spoken = f"{text} nudge."
        speech = synth(spoken, sid, speed)
    else:
        spoken = text + "."
        speech = synth(spoken, sid, speed)
    speech *= 10 ** (SPEECH_DBFS / 20) / active_rms(speech)
    trail = POS_TRAIL_S if kind == "pos" else NEG_TRAIL_S
    x = np.concatenate([silence(LEAD_SILENCE_S), speech, silence(trail)])
    x = np.clip(x, -1.0, 32767 / 32768)
    clip = Clip(
        id=job["id"],
        kind=kind,
        group=group,
        text=spoken,
        speaker=sid,
        speed=speed,
        split=job["split"],
        duration_s=len(x) / SR,
        speech_start_s=LEAD_SILENCE_S,
        speech_end_s=LEAD_SILENCE_S + len(speech) / SR,
    )
    return clip, x


def jobs(reps_pos: int, reps_neg: int) -> list[dict]:
    rng = random.Random(1234)
    out = []

    def assign(n: int):
        # Balanced: every rep gets a different speaker; dev/test follows the speaker index.
        picks = rng.sample(range(len(SPEAKERS)), n)
        return [(SPEAKERS[i], "dev" if i % 2 == 0 else "test", SPEEDS[rng.randrange(3)]) for i in picks]

    for si, text in enumerate(REMINDERS):
        for mode in ("comma", "nopause", "pause"):
            for r, (sid, split, speed) in enumerate(assign(reps_pos)):
                out.append(dict(id=f"pos-{mode}-{si:02d}-{r}", kind="pos", group=mode, text=text,
                                speaker=sid, split=split, speed=speed))
    for group, texts in HARD_NEGATIVES.items():
        for ti, text in enumerate(texts):
            for r, (sid, split, speed) in enumerate(assign(reps_neg)):
                out.append(dict(id=f"neg-{group}-{ti:02d}-{r}", kind="neg", group=group, text=text,
                                speaker=sid, split=split, speed=speed))
    for ti, text in enumerate(PLAIN_NEGATIVES):
        for r, (sid, split, speed) in enumerate(assign(max(2, reps_neg // 2))):
            out.append(dict(id=f"neg-plain-{ti:02d}-{r}", kind="neg", group="plain", text=text,
                            speaker=sid, split=split, speed=speed))
    return out


def _work(job: dict) -> dict:
    out_dir = CACHE / "corpus" / "clean"
    clip, x = build_clip(job)
    sf.write(out_dir / f"{clip.id}.wav", x, SR, subtype="PCM_16")
    return asdict(clip)


def make_babble(seconds: float = 60.0) -> np.ndarray:
    """Four overlapping talkers made from sentences and speakers that are not in the corpus."""
    rng = random.Random(99)
    total = int(seconds * SR)
    mix = np.zeros(total, dtype=np.float32)
    for talker in range(4):
        track = []
        while sum(len(t) for t in track) < total:
            sid = BABBLE_SPEAKERS[rng.randrange(len(BABBLE_SPEAKERS))]
            s = synth(BABBLE_SENTENCES[rng.randrange(len(BABBLE_SENTENCES))], sid, rng.choice(SPEEDS))
            track += [s / active_rms(s), silence(rng.uniform(0.05, 0.3))]
        t = np.concatenate(track)
        offset = rng.randrange(SR * 3)
        mix += np.roll(t[:total], offset)
    return mix / np.sqrt(np.mean(mix**2))


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--reps-pos", type=int, default=6, help="speakers per positive sentence and mode")
    ap.add_argument("--reps-neg", type=int, default=8, help="speakers per hard-negative sentence")
    ap.add_argument("--workers", type=int, default=max(1, (os.cpu_count() or 2) // 2))
    args = ap.parse_args()

    if not (TTS_DIR / "en_US-libritts_r-medium.onnx").exists():
        raise SystemExit("TTS model missing: run ./fetch_models.sh first")
    corpus = CACHE / "corpus"
    (corpus / "clean").mkdir(parents=True, exist_ok=True)
    for old in (corpus / "clean").glob("*.wav"):
        old.unlink()

    all_jobs = jobs(args.reps_pos, args.reps_neg)
    with cf.ProcessPoolExecutor(args.workers) as ex:
        clips = list(ex.map(_work, all_jobs, chunksize=4))
        babble = ex.submit(make_babble).result()
    sf.write(corpus / "babble.wav", babble * 0.1, SR, subtype="PCM_16")
    with open(corpus / "manifest.jsonl", "w") as f:
        for c in clips:
            f.write(json.dumps(c) + "\n")
    pos = sum(c["kind"] == "pos" for c in clips)
    hours = sum(c["duration_s"] for c in clips if c["kind"] == "neg") / 3600
    print(f"wrote {len(clips)} clips ({pos} positive, {len(clips) - pos} negative, {hours:.3f} h of negative audio)")


if __name__ == "__main__":
    main()
