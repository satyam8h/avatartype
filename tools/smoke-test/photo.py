#!/usr/bin/env python3
# Copyright (C) 2026 The Avatartype authors. All rights reserved.
#
# Writes a portrait test photo: coloured bands from top to bottom with a dark grid, so a screenshot shows
# which part is visible, whether it is stretched and how blurred it is. Usage: photo.py OUT.png
import struct
import sys
import zlib

WIDTH, HEIGHT, SQUARE = 1500, 2000, 100
BANDS = [(230, 60, 60), (240, 160, 40), (235, 220, 60), (70, 180, 80), (50, 170, 200), (60, 90, 210), (150, 70, 200), (230, 120, 180)]


def row(y):
    if y % SQUARE < 8:
        return bytes((20, 20, 20)) * WIDTH
    colour = bytes(BANDS[y * len(BANDS) // HEIGHT])
    square = bytes((20, 20, 20)) * 8 + colour * (SQUARE - 8)
    return square * (WIDTH // SQUARE)


def chunk(kind, data):
    return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))


pixels = b"".join(b"\0" + row(y) for y in range(HEIGHT))
with open(sys.argv[1], "wb") as out:
    out.write(b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", WIDTH, HEIGHT, 8, 2, 0, 0, 0))
              + chunk(b"IDAT", zlib.compress(pixels)) + chunk(b"IEND", b""))
