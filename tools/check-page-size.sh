#!/usr/bin/env bash
# Copyright (C) 2026 The Avatartype authors. All rights reserved.
#
# Google Play and newer phones need 64-bit libraries aligned to memory pages of 16 KB: check-page-size.sh APK
set -euo pipefail
work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
unzip -qo "$1" 'lib/arm64-v8a/*' 'lib/x86_64/*' -d "$work"
bad=0
for f in "$work"/lib/*/*.so; do
    for align in $(readelf -lW "$f" | awk '$1 == "LOAD" { print $NF }'); do
        if (( align < 16384 )); then echo "::error::${f#"$work"/} is aligned to $align, not to 16384"; bad=1; break; fi
    done
done
[ "$bad" = 0 ] && echo "All 64-bit libraries are aligned to 16 KB"
exit $bad
