#!/usr/bin/env bash
# Copyright (C) 2026 The Avatartype authors. All rights reserved.
#
# Builds the LatinIME engine for this computer and runs HostTest on a desktop JVM with the real
# English dictionary. Much faster than a full Android build when changing engine or glue code.
# Needs: CMake >= 4.0 (e.g. `pip install cmake`), a C++17 compiler, JDK 17+.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
OUT="${OUT:-/tmp/avatartype-hosttest}"
JAVA_HOME="${JAVA_HOME:-$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")}"
OS_INCLUDE="$(ls -d "$JAVA_HOME"/include/*/ | grep -v '/include/$' | head -1)"
rm -rf "$OUT/classes"
mkdir -p "$OUT/build" "$OUT/classes"
LOG="$OUT/build.log"
if ! { cmake -S "$ROOT/libnative/latinime" -B "$OUT/build" -DCMAKE_BUILD_TYPE=Release -Wno-dev \
        -DCMAKE_CXX_FLAGS="-I$JAVA_HOME/include -I$OS_INCLUDE -w" \
    && cmake --build "$OUT/build" -j; } > "$LOG" 2>&1; then
    tail -40 "$LOG"
    echo "Engine build failed, full log: $LOG"
    exit 1
fi
javac -d "$OUT/classes" $(find "$ROOT/lib/native/src/main/java" -name '*.java') \
    "$ROOT/tools/latinime-hosttest/HostTest.java"
java -Djava.library.path="$OUT/build" -cp "$OUT/classes" HostTest \
    "$ROOT/app/src/main/assets/ime/dict/latinime/main_en.dict"
