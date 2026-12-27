#!/usr/bin/env bash
# Copyright (C) 2026 The Avatartype authors. All rights reserved.
#
# Tests voice typing on this computer: tools/voice/run.sh [PACK RECORDING...], see VoiceTest.java.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
OUT="${OUT:-/tmp/avatartype-voicetest}"; mkdir -p "$OUT/classes"
unset JAVA_TOOL_OPTIONS
SRC="$ROOT/lib/native/src/main/java/com/avatartype"
javac -encoding UTF-8 -d "$OUT/classes" "$SRC/latinime/HindiScript.java" "$SRC/latinime/HindiToLatin.java" "$SRC"/voice/*.java \
    "$ROOT/tools/voice/VoiceTest.java"
if [ $# -gt 0 ]; then
    cmake -S "$ROOT/libnative/voice" -B "$OUT/build" -DCMAKE_BUILD_TYPE=Release > /dev/null
    cmake --build "$OUT/build" -j"$(nproc)" --target avatartype_voice | tail -1
fi
java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Djava.library.path="$OUT/build" -cp "$OUT/classes" VoiceTest \
    "$ROOT/app/src/main/assets/ime/dict/latinime/hindi_latin.tsv" "$@"
