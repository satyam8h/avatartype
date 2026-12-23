#!/usr/bin/env bash
# Copyright (C) 2026 The Avatartype authors. All rights reserved.
#
# Prints the English and Hinglish scoreboard and fails if a score dropped below baseline.tsv.
# After a real improvement run it with --update and commit the new baseline.
# Needs: CMake, a C++17 compiler, JDK 17+.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/../.." && pwd)"
export OUT="${OUT:-/tmp/avatartype-hosttest}"
unset JAVA_TOOL_OPTIONS
bash "$ROOT/tools/latinime-hosttest/build.sh"
javac -cp "$OUT/classes" -d "$OUT/classes" "$HERE/Scoreboard.java"
java -Djava.library.path="$OUT/build" -cp "$OUT/classes" Scoreboard \
    "$ROOT/app/src/main/assets/ime/dict/latinime/main_en.dict" "$HERE/data" "$HERE/baseline.tsv" "$@"
