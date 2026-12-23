#!/usr/bin/env python3
# Copyright (C) 2026 The Avatartype authors. All rights reserved.
#
# Compares pictures of the old and the new build ("look-old-x.png" with "look-new-x.png") below the text field and
# prints how much differs. A redrawn keyboard should look the same unless a change was intended.
import glob
import os
import sys

from PIL import Image, ImageChops

for old in sorted(glob.glob(os.path.join(sys.argv[1], "look-old-*.png"))):
    name = os.path.basename(old)[len("look-old-"):-len(".png")]
    a, b = (Image.open(p).convert("RGB") for p in (old, old.replace("look-old-", "look-new-")))
    box = (0, 1500, a.width, a.height)
    diff = ImageChops.difference(a.crop(box), b.crop(box)).convert("L")
    histogram = diff.histogram()
    changed = sum(histogram[25:]) / sum(histogram) * 100
    print(f"LOOK {name}: {changed:.2f}% of the keyboard differs visibly, area {diff.point(lambda v: 255 if v > 24 else 0).getbbox()}")
