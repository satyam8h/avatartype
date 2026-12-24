#!/usr/bin/env bash
# Copyright (C) 2026 The Avatartype authors. All rights reserved.
#
# Runs real English swipes (tools/swipe/data) through the engine and fails if fewer of them are right than before.
# Needs: CMake, a C++17 compiler, JDK 17+.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/../.." && pwd)"
export OUT="${OUT:-/tmp/avatartype-hosttest}"
unset JAVA_TOOL_OPTIONS
bash "$ROOT/tools/latinime-hosttest/build.sh"
javac -cp "$OUT/classes" -d "$OUT/classes" "$HERE/SwipeTest.java"
java -Djava.library.path="$OUT/build" -cp "$OUT/classes" com.avatartype.latinime.SwipeTest \
    "$ROOT/app/src/main/assets/ime" "$HERE/data/english-swipes.tsv" --gate "$@"
