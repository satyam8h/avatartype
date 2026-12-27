#!/usr/bin/env bash
# Copyright (C) 2026 The Avatartype authors. All rights reserved.
#
# Makes the voice pack and a recording for the emulator test from their public sources: get-voice.sh OUT_DIR
# See docs/voice.md for the sources and licences. Nothing of this is published.
set -euo pipefail
OUT=$1; mkdir -p "$OUT"
HERE="$(cd "$(dirname "$0")" && pwd)"
WORK=$(mktemp -d)
MODEL=https://huggingface.co/trysem/indicconformer-120m-onnx/resolve/2ac405dd8149db2f0fe3ee5354163e85a15f09af/hi
FLEURS=https://huggingface.co/datasets/google/fleurs/resolve/70bb2e84b976b7e960aa89f1c648e09c59f894dd/data/hi_in/audio/test.tar.gz
CLIP=test/10027305580492162464.wav

curl -fsSL --retry 3 -o "$WORK/model.onnx" "$MODEL/model.onnx"
curl -fsSL --retry 3 -o "$WORK/vocab.json" "$MODEL/vocab.json"
echo "fb362cae38fd183546d92a614bab2dcb6098702d53efb8e2f6fe850cda43e0d1  $WORK/model.onnx" | sha256sum -c -
echo "69fb197067f139f7961e70fed986274f366c7d1c26f777aada635f6237b75d43  $WORK/vocab.json" | sha256sum -c -
python3 -m venv "$WORK/venv"; "$WORK/venv/bin/pip" install -q onnx numpy gguf
"$WORK/venv/bin/python" "$HERE/../voice/convert.py" "$WORK/model.onnx" "$WORK/vocab.json" "$OUT/avatartype-voice-hindi.gguf"

# The clip is near the start of the archive; the rest isn't downloaded.
(curl -fsSL "$FLEURS" 2> /dev/null || true) | tar xz -C "$WORK" --occurrence=1 "$CLIP" 2> /dev/null || true
"$WORK/venv/bin/python" - "$WORK/$CLIP" "$OUT/speech.raw" <<'P'
import struct, sys
import numpy as np
data = open(sys.argv[1], "rb").read()
at, kind = 12, None
while at + 8 <= len(data):
    name, size = data[at:at + 4], struct.unpack("<I", data[at + 4:at + 8])[0]
    if name == b"fmt ":
        kind = struct.unpack("<HHIIHH", data[at + 8:at + 24])
    if name == b"data":
        sound = data[at + 8:at + 8 + size]
    at += 8 + size + size % 2
assert kind[1:3] == (1, 16000), kind
samples = np.frombuffer(sound, "<f4") * 32767 if kind[0] == 3 else np.frombuffer(sound, "<i2")
np.clip(samples, -32768, 32767).astype("<i2").tofile(sys.argv[2])
P
printf 'dikhaya gaya hai' > "$OUT/expected.txt"
rm -rf "$WORK"
ls -l "$OUT"
