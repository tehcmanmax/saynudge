#!/usr/bin/env bash
# Downloads the TTS voice used to synthesise the corpus into .cache/ (gitignored).
# The keyword model itself is read straight from app/src/main/assets/kws/.
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p .cache
cd .cache
name=vits-piper-en_US-libritts_r-medium
if [ ! -f "$name/en_US-libritts_r-medium.onnx" ]; then
  curl -fSL -o "$name.tar.bz2" \
    "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/$name.tar.bz2"
  tar xjf "$name.tar.bz2"
  rm "$name.tar.bz2"
fi
echo "TTS model ready in .cache/$name"
