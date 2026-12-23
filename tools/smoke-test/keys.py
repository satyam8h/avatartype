#!/usr/bin/env python3
# Copyright (C) 2026 The Avatartype authors. All rights reserved.
#
# Prints `input tap` commands that type letters on the default QWERTY layout of a 1080x2400,
# 420 dpi emulator. "_" is the space bar, "<" backspace, "." the full stop,
# "^" a slightly moving tap just above the space bar, "%1" to "%3" taps the first to third suggestion for a
# short word.
import re
import sys

ROWS = [("qwertyuiop", 54, 1755), ("asdfghjkl", 108, 1905), ("zxcvbnm", 216, 2055)]
KEY_WIDTH = 108
SUGGESTION_Y = 1630
SUGGESTION_X = [540, 250, 830]  # The best one is in the middle, the second on the left.

for token in re.findall(r"%\d|[_<.^]|[a-z]", sys.argv[1]):
    if token[0] == "%":
        x, y = SUGGESTION_X[int(token[1]) - 1], SUGGESTION_Y
    elif token == "_":
        x, y = 600, 2198
    elif token == "^":
        print("input swipe 600 2115 603 2112 80")
        continue
    elif token == "<":
        x, y = 990, 2050
    elif token == ".":
        x, y = 855, 2198
    else:
        x, y = next((x0 + row.index(token) * KEY_WIDTH, y) for row, x0, y in ROWS if token in row)
    print(f"input tap {x} {y}")
