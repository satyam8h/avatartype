#!/usr/bin/env bash
# Copyright (C) 2026 The Avatartype authors. All rights reserved.
#
# Does the clipboard button react to every tap? Counts it for the previous build and for the new one, so that a slow test
# machine can be told from a real fault. Run by CI instead of run.sh when the commit message has "[taps]".
# Usage: taps.sh OLD_APK NEW_APK OUT_DIR
set -uo pipefail
OLD=$1; NEW=$2; OUT=$3; mkdir -p "$OUT"
PKG=com.avatartype.keyboard.debug
IME=$PKG/dev.patrickgold.florisboard.FlorisImeService
sh_() { adb shell "$@" | tr -d '\r'; }
# In the paste check the enter key is green; in the clipboard panel there is no enter key.
is_open() {
    adb exec-out screencap -p > /tmp/s.png
    python3 -c "
from PIL import Image
r, g, b = Image.open('/tmp/s.png').convert('RGB').getpixel((1040, 2150))
raise SystemExit(0 if not (g > r + 40 and g > b + 40) else 1)"
}
count() {
    local fresh=0 later=0 round n
    for round in 1 2 3 4 5 6 7 8; do
        sh_ am force-stop $PKG; sleep 2
        for _ in $(seq 20); do sh_ ime list -a -s | grep -q "$IME" && break; sleep 1; done
        sh_ ime enable $IME > /dev/null; sh_ ime set $IME > /dev/null
        sh_ am start -n $PKG/dev.patrickgold.florisboard.app.devtools.PasteCheckActivity > /dev/null
        for _ in $(seq 30); do sh_ dumpsys input_method | grep "mInputShown=true" > /dev/null && break; sleep 2; done
        sleep 8
        is_open && echo "$1 round $round: the keyboard isn't there"
        sh_ input tap 764 1620; sleep 4
        if is_open; then fresh=$((fresh + 1)); sh_ input tap 48 1620; sleep 3; else cp /tmp/s.png "$OUT/$1-fresh-$round.png"; adb logcat -d -t 300 | grep -iE "$PKG|florisboard|Choreographer|InputDispatcher" | tail -15; fi
        for n in 1 2 3; do
            sh_ input tap 764 1620; sleep 3
            if is_open; then later=$((later + 1)); sh_ input tap 48 1620; sleep 3; else cp /tmp/s.png "$OUT/$1-later-$round-$n.png"; fi
        done
    done
    echo "TAPS $1: first tap after a start $fresh of 8, later taps $later of 24"
}
adb root > /dev/null; adb wait-for-device; sleep 3
sh_ settings put global hide_error_dialogs 1 > /dev/null
sh_ settings put global window_animation_scale 0 > /dev/null
sleep 45
python3 -c "import PIL" 2>/dev/null || pip install -q pillow
adb install "$OLD" | tail -1; count previous
adb install -r "$NEW" | tail -1; count new
