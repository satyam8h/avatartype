#!/usr/bin/env bash
# Copyright (C) 2026 The Avatartype authors. All rights reserved.
#
# Builds the LatinIME engine and its Java glue for this computer into $OUT.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
OUT="${OUT:-/tmp/avatartype-hosttest}"
JAVA_HOME="${JAVA_HOME:-$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")}"
OS_INCLUDE="$(ls -d "$JAVA_HOME"/include/*/ | grep -v '/include/$' | head -1)"
rm -rf "$OUT/classes" "$OUT/src"
mkdir -p "$OUT/build" "$OUT/classes"
SRC="$ROOT/libnative/latinime"
# The Android build asks for CMake 4, but the engine itself also builds with older versions.
if [ "$(cmake --version | sed -n '1s/[^0-9]*\([0-9]*\).*/\1/p')" -lt 4 ]; then
    cp -r "$SRC" "$OUT/src"
    SRC="$OUT/src"
    sed -i 's/^cmake_minimum_required(VERSION 4[^)]*)/cmake_minimum_required(VERSION 3.22)/' "$SRC/CMakeLists.txt"
fi
LOG="$OUT/build.log"
if ! { cmake -S "$SRC" -B "$OUT/build" -DCMAKE_BUILD_TYPE=Release -DSWIPE_DIR="$ROOT/libnative/swipe" -Wno-dev \
        -DCMAKE_CXX_FLAGS="-I$JAVA_HOME/include -I$OS_INCLUDE -w" \
    && cmake --build "$OUT/build" -j; } > "$LOG" 2>&1; then
    tail -40 "$LOG"
    echo "Engine build failed, full log: $LOG"
    exit 1
fi
javac -d "$OUT/classes" $(find "$ROOT/lib/native/src/main/java" -name '*.java')
