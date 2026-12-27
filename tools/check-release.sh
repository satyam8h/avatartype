#!/usr/bin/env bash
# Copyright (C) 2026 The Avatartype authors. All rights reserved.
#
# The promises a release has to keep: check-release.sh APK [unsigned]
set -euo pipefail
tools=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
die() { echo "::error::$*"; exit 1; }
permissions=$("$tools/aapt2" dump permissions "$1"); echo "$permissions"
[[ "$permissions" != *INTERNET* && "$permissions" != *ACCESS_NETWORK* ]] || die "The app asks for network access"
badging=$("$tools/aapt2" dump badging "$1")
[[ "$badging" == *"package: name='com.avatartype.keyboard' "* ]] || die "Wrong app ID"
[[ "$badging" != *application-debuggable* ]] || die "The app is debuggable"
[[ "$badging" == *"application-label:'Avatartype'"* ]] || die "Wrong app name"
head -1 <<< "$badging"
files=$(unzip -l "$1")
[[ "$files" == *assets/license/credits.txt* ]] || die "Credits are missing"
[[ "$files" == *LICENSE-FUTO-Swipe.md* ]] || die "The licence of the swipe model is missing"
bash "$(dirname "$0")/check-page-size.sh" "$1"
if [ "${2:-}" != unsigned ]; then
    certs=$("$tools/apksigner" verify --print-certs "$1")
    [[ "$certs" != *f3101cf37c264e15a10c4d1eb64960ec64d12ba19e57a0fc3ae19cdee3a810a4* ]] || die "Signed with the public dev key"
    grep SHA-256 <<< "$certs"
fi
echo "Release checks passed"
