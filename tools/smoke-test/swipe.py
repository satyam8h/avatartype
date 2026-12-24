#!/usr/bin/env python3
# Copyright (C) 2026 The Avatartype authors. All rights reserved.
#
# Prints shell commands that swipe a word on the emulator's QWERTY keyboard (1080 pixels wide), from key to key.
# Usage: swipe.py WORD [hold]. With hold the finger stays on the last key.
import sys

ROWS = {"qwertyuiop": (54, 1755), "asdfghjkl": (108, 1905), "zxcvbnm": (216, 2055)}
STEPS = 4

keys = {letter: (left + 108 * i, y) for row, (left, y) in ROWS.items() for i, letter in enumerate(row)}
places = [keys[letter] for letter in sys.argv[1]]
print(f"input motionevent DOWN {places[0][0]} {places[0][1]}")
for (x, y), (to_x, to_y) in zip(places, places[1:]):
    for i in range(1, STEPS + 1):
        print(f"input motionevent MOVE {x + (to_x - x) * i // STEPS} {y + (to_y - y) * i // STEPS}")
if sys.argv[2:] != ["hold"]:
    print(f"input motionevent UP {places[-1][0]} {places[-1][1]}")
