#!/usr/bin/env bash
# Copyright (C) 2026 The Avatartype authors. All rights reserved.
#
# Puts NOTICE and the licence texts that have to come with the app into the Credits screen.
set -euo pipefail
cd "$(dirname "$0")/.."
line="----------------------------------------"
{
    cat NOTICE
    printf '\n%s\nggml\n%s\n\n' "$line" "$line"; cat libnative/voice/ggml/LICENSE
    printf '\n%s\nIndicConformer (voice pack), by AI4Bharat\n%s\n\nThe MIT License above also applies to this model, with AI4Bharat as the copyright holder.\n' "$line" "$line"
} > app/src/main/assets/license/credits.txt
