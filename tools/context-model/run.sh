#!/usr/bin/env bash
# Copyright (C) 2026 The Avatartype authors. All rights reserved.
#
# Stage 4A test: does a context model beat the next-word tables of the app? Needs the datasets of tools/nextword in
# /home/claude/ds (or DATASETS=...), numpy, CMake, a C++17 compiler and JDK 17+. Add "nn" to train the neural model too
# (about 1.5 hours on two cores).
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"; ROOT="$(cd "$HERE/../.." && pwd)"
export WORK="${WORK:-/tmp/context-model}" OUT="${OUT:-/tmp/avatartype-hosttest}"; mkdir -p "$WORK"
unset JAVA_TOOL_OPTIONS
python3 "$HERE/corpus.py"
bash "$ROOT/tools/latinime-hosttest/build.sh"
javac -cp "$OUT/classes" -d "$OUT/classes" "$HERE/NextWordTest.java"
echo "== The app as it is"
java -Djava.library.path="$OUT/build" -cp "$OUT/classes" com.avatartype.latinime.NextWordTest "$ROOT/app/src/main/assets/ime/dict/latinime" en,hi,chat
echo "== n-gram models"
(cd "$WORK" && PYTHONPATH="$HERE" python3 "$HERE/kn.py" && PYTHONPATH="$HERE" python3 -c "
import kn
m=kn.KN([('hi_train.txt',1),('hi_phr.txt',3)],4); print('4-word n-gram, chat:', kn.evaluate(m,'chat_eval.txt'))")
if [ "${1:-}" = nn ]; then (cd "$WORK" && python3 "$HERE/nn.py" && PYTHONPATH="$HERE" python3 "$HERE/mix.py"); fi
