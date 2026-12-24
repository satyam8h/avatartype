#!/usr/bin/env python3
# Copyright (C) 2026 The Avatartype authors. All rights reserved.
#
# Writes a text of exactly N UTF-16 characters (as Android counts them) to FILE and prints its CRC-32 in UTF-8, the way
# the paste check shows it. Lines of code, Hinglish, Hindi script and emoji, so a piece of a paste could break a character
# in two if the keyboard got it wrong.
import sys
import zlib

n, path = int(sys.argv[1]), sys.argv[2]
parts = ["for (int i = 0; i < n; i++) { total += values[i]; }", "kal subah milte hain, theek hai?", "नमस्ते दुनिया",
         "😀🙂👍", "const url = \"https://example.com/a?b=c&d=e\";", "\tindented line with a tab"]
out, units, i = [], 0, 0
while units < n:
    line = f"{i:06d} {parts[i % len(parts)]}\n"
    for ch in line:
        size = 2 if ord(ch) > 0xFFFF else 1
        if units + size > n:
            units = n
            break
        out.append(ch)
        units += size
    i += 1
text = "".join(out)
with open(path, "w", encoding="utf-8", newline="") as f:
    f.write(text)
print("%08x" % (zlib.crc32(text.encode("utf-8")) & 0xFFFFFFFF))
