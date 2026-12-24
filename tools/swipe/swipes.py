#!/usr/bin/env python3
# Copyright (C) 2026 The Avatartype authors. All rights reserved.
#
# Takes swipes out of FUTO's collection (https://huggingface.co/datasets/futo-org/swipe.futo.org, MIT) for SwipeTest.
# One line per swipe: word, the sentence before it, and the path as x,y,time (thousandths of the letter area, ms).
# Usage: swipes.py test.jsonl COUNT OUT.tsv. Picks evenly over the whole file, so many different people are in it.
import json
import sys

source, count, target = sys.argv[1], int(sys.argv[2]), sys.argv[3]
lines = open(source, encoding="utf-8").readlines()
step = max(1, len(lines) // count)
with open(target, "w", encoding="utf-8") as out:
    for line in lines[::step][:count]:
        swipe = json.loads(line)
        word = swipe["word"].strip(".,!?;:\"“”()")
        if sum(c.isalpha() for c in word) < 2 or any(c.isdigit() for c in word):
            continue
        before = swipe["sentence"].split(" ")[:swipe["word_idx"]]
        start = swipe["data"][0]["t"]
        path = " ".join(f"{round(p['x'] * 1000)},{round(p['y'] * 1000)},{round(p['t'] - start)}" for p in swipe["data"])
        out.write(f"{word}\t{' '.join(before)}\t{path}\n")
