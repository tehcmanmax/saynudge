# Keyword-spotting evaluation suite

Offline evaluation tools for Saynudge's bundled `sherpa-onnx` `"nudge"` keyword spotter (`app/src/main/assets/kws/`).

## Setup

```bash
cd tools/kws-eval
python3 -m venv .venv
.venv/bin/pip install -r requirements.txt
./fetch_models.sh
.venv/bin/python make_corpus.py
```

`make_corpus.py` generates a deterministic synthetic evaluation corpus under `.cache/corpus/` covering positive stop utterances and hard negatives (`notch`, `nudged`, `knowledge`, `judge`, `nudge` mid-sentence) across multiple acoustic conditions (`clean`, `pink10`, `babble10`, `quiet`).

## Running comparisons

```bash
.venv/bin/python evaluate.py check-file --conditions clean
.venv/bin/python evaluate.py compare \
  --conditions clean,pink10,babble10,quiet \
  --candidate 'old_4var=nudge:4.0:0.02,notch:3.0:0.03,nodge:3.0:0.03,nadge:3.0:0.03@1' \
  --candidate 'nudge_ntb1=nudge:4.0:0.02@1'
```

`APP` in `evaluate.py` mirrors the current bundled config (`nudge:4.0:0.02` with `num_trailing_blanks=2`) and scores hits through a port of `NudgeStopDecider`'s adaptive noise-floor and keyword-cap logic. Each config writes its own cached `keywords_file` atomically under `.cache/keywords/` so `sherpa-onnx` evaluates only that config's keyword lines rather than appending to `nudge_keywords.txt`.

## Reference results

Measured across `clean`, `pink10`, `babble10`, and `quiet` (736 clips per condition, 432 positive and 304 negative, 1.14 hours of negative audio, `split=all`):

| Config | Recall | Stop rate | False triggers/h | False stops/h | False stop % | Latency p50 / p90 |
| :--- | ---: | ---: | ---: | ---: | ---: | ---: |
| Old default (`nudge` + `notch`/`nodge`/`nadge`, `ntb=1`) | 82.8% | 75.3% | 192.0 | 59.0 | 5.5% | 420 / 560 ms |
| `nudge` only (`:4.0 #0.02`, `ntb=1`) | 83.9% | 75.9% | 135.6 | 24.7 | 2.3% | 420 / 580 ms |
| `nudge` only (`:4.0 #0.02`, `ntb=2`) | 83.9% | 74.8% | 93.3 | 14.1 | 1.3% | 460 / 620 ms |

- All splits (`split=all`, 1.0 s negative tail): removing the three soundalikes cut false stops by 58% (`59.0/h -> 24.7/h`), and raising `numTrailingBlanks` from 1 to 2 brought the combined reduction to 76% (`59.0/h -> 14.1/h`, `67 -> 16` total false stops: `notch` `41 -> 2`, `nudged` `11 -> 4`, `nudge_mid` `10 -> 7`, `knowledge` `4 -> 2`, `budget` `1 -> 1`).
- Held-out `test` split (1.0 s negative tail): recall `80.8% -> 82.2%`, stop rate `72.3% -> 72.1%`, false stops/h `64.5 -> 16.5` (`-74%`), false stop rate `6.0% -> 1.5%`.
- Note on negative tails: `make_corpus.py` appends `NEG_TRAIL_S = 1.0` s of trailing audio after negative clips, so a hit firing >300 ms after speech end cannot complete the 700 ms confirmation window. Because `ntb=2` adds ~40 ms of latency, it pushes more late hits past that 1.0 s cutoff. Re-evaluating with a 2.8 s trailing tail yields a 53% overall false-stop reduction (`117 -> 55`, with `-50%` from removing soundalikes alone and `nudged` unchanged once the speaker pauses).
