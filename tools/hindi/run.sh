#!/usr/bin/env bash
# Copyright (C) 2026 The Avatartype authors. All rights reserved.
#
# Checks the Hindi conversion with the model in the app: rules that must hold, and the scores on the chat sentences.
# Other files of "roman TAB hindi" lines can be added as arguments, -v shows the mistakes.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
OUT="${OUT:-/tmp/avatartype-hindi}"; mkdir -p "$OUT"
unset JAVA_TOOL_OPTIONS
SRC="$ROOT/lib/native/src/main/java/com/avatartype/latinime"
javac -encoding UTF-8 -d "$OUT" "$SRC/HindiScript.java" "$SRC/HindiChoices.java" "$ROOT/tools/hindi/HindiTest.java"
java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -cp "$OUT" com.avatartype.latinime.HindiTest \
    "$ROOT/app/src/main/assets/ime/dict/latinime/hindi.bin" "$ROOT/tools/hindi/data/chat-dev.tsv" "$ROOT/tools/hindi/data/chat-exam.tsv" "$@"
