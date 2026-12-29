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
.venv/bin/python evaluate.py compare \
  --conditions clean,pink10,babble10,quiet \
  --candidate 'old_4var=nudge:4.0:0.02,notch:3.0:0.03,nodge:3.0:0.03,nadge:3.0:0.03@1' \
  --candidate 'nudge_ntb1=nudge:4.0:0.02@1'
```

`APP` in `evaluate.py` mirrors the current bundled config (`nudge:4.0:0.02` with `num_trailing_blanks=2`). Each config writes its own cached `keywords_file` under `.cache/keywords/` so `sherpa-onnx` evaluates only that config's keyword lines rather than appending to `nudge_keywords.txt`.

## Reference results

Measured across `clean`, `pink10`, `babble10`, and `quiet` (736 clips per condition, 432 positive and 304 negative, 1.14 hours of negative audio):

| Config | Recall | Stop rate | False triggers/h | False stops/h | False stop % | Latency p50 / p90 |
| :--- | ---: | ---: | ---: | ---: | ---: | ---: |
| Old default (`nudge` + `notch`/`nodge`/`nadge`, `ntb=1`) | 82.8% | 57.3% | 192.0 | 59.9 | 5.6% | 420 / 560 ms |
| `nudge` only (`:4.0 #0.02`, `ntb=1`) | 83.9% | 57.5% | 135.6 | 32.6 | 3.0% | 420 / 580 ms |
| `nudge` only (`:4.0 #0.02`, `ntb=2`) | 83.9% | 57.1% | 93.3 | 15.8 | 1.5% | 460 / 620 ms |

On the held-out `test` split, `nudge` only with `numTrailingBlanks = 2` raised recall from 80.8% to 82.2% and cut false stops from 56.3/h (5.2%) to 11.6/h (1.1%), eliminating `notch` false stops (29 to 0) and cutting `nudged` false stops (15 to 4).
