#!/usr/bin/env python3
# Copyright (C) 2026 The Avatartype authors. All rights reserved.
"""The exam for stage 2A: are Hinglish words recognised that nobody looked at while building the dictionary?

    git clone --depth 1 https://github.com/google-research-datasets/Hinglish-TOP-Dataset DIR
    python3 tools/hinglish/exam.py DIR

Takes every word of the human-written test sentences that English doesn't know and that is written in small letters
(so mostly not a name), and draws 300 of them at random. Nothing is sorted out by hand, so typing mistakes and foreign
names in the test sentences count as misses. Never add words to the dictionary because this exam missed them, or it
is no exam any more.
"""
import collections
import os
import random
import re
import sys

import build


def main():
    path = os.path.join(sys.argv[1], "Dataset/Human Annotated Data/test.tsv")
    counts, small = collections.Counter(), collections.Counter()
    for line in list(open(path, encoding="utf-8"))[1:]:
        for word in re.findall(r"[A-Za-z']+", line.split("\t")[1]):
            counts[word.lower()] += 1
            small[word.lower()] += word.islower()
    english = build.read_english()
    suggested, recognised = build.hinglish_words(english)
    names = {w.lower() for w in build.name_words()}
    known = set(suggested) | set(recognised) | names
    words = sorted(w for w in counts if w not in english and len(w) > 1 and small[w] * 2 > counts[w])

    def share(selection):
        return 100 * sum(w in known for w in selection) / len(selection)

    for label, selection in [
        ("300 random words that were used at least twice", random.Random(2026).sample([w for w in words if counts[w] > 1], 300)),
        ("300 random words, including those used once", random.Random(2026).sample(words, 300)),
    ]:
        missed = [w for w in selection if w not in known]
        print(f"{label}: {share(selection):.1f}% recognised\n   missed: {' '.join(missed)}")
    total = sum(counts[w] for w in words)
    print(f"All words as often as they are used ({total}): "
          f"{100 * sum(counts[w] for w in words if w in known) / total:.1f}% recognised")


if __name__ == "__main__":
    main()
