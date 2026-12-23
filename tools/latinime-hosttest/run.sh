#!/usr/bin/env bash
# Copyright (C) 2026 The Avatartype authors. All rights reserved.
#
# Builds the LatinIME engine for this computer and runs HostTest and LearnTest on a desktop JVM with the real
# English dictionary. Much faster than a full Android build when changing engine or glue code.
# Needs: CMake, a C++17 compiler, JDK 17+.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
export OUT="${OUT:-/tmp/avatartype-hosttest}"
unset JAVA_TOOL_OPTIONS
bash "$ROOT/tools/latinime-hosttest/build.sh"
javac -cp "$OUT/classes" -d "$OUT/classes" "$ROOT/tools/latinime-hosttest/HostTest.java" "$ROOT/tools/latinime-hosttest/LearnTest.java"
java -Djava.library.path="$OUT/build" -cp "$OUT/classes" HostTest \
    "$ROOT/app/src/main/assets/ime/dict/latinime/main_en.dict"
java -Djava.library.path="$OUT/build" -cp "$OUT/classes" LearnTest \
    "$ROOT/app/src/main/assets/ime/dict/latinime/main_en.dict"
