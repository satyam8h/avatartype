#!/usr/bin/env bash
# Copyright (C) 2026 The Avatartype authors. All rights reserved.
#
# Fetches the data for build.py into a folder: tools/hindi/count.sh DATA. Needs 4 GB of disk, pyarrow and g++.
# Only counts of words and pairs are kept from the web text.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
mkdir -p "$1"; cd "$1"
HF=https://huggingface.co/datasets
[ -f hin.zip ] || curl -fsSL -o hin.zip "$HF/ai4bharat/Aksharantar/resolve/e418c1fc928d9f5393af33268472cf20c1891be8/hin.zip"
[ -f glot.parquet ] || curl -fsSL -o glot.parquet "$HF/cis-lmu/GlotCC-V1/resolve/9ad140b6be3ac7b539606a2b4809b49d122823de/v1.0/hin-Deva/hin-Deva_0.parquet"
g++ -O3 -march=native -o count "$HERE/count.cpp"
python3 - <<'P' | ./count
import sys
import pyarrow.parquet as pq
size = 0
for batch in pq.ParquetFile("glot.parquet", memory_map=True).iter_batches(batch_size=200, columns=["content"]):
    for text in batch.column(0):
        line = text.as_py().encode()
        size += len(line)
        sys.stdout.buffer.write(line + b"\n")
    if size > 1.6e9:
        break
P
