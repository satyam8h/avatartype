# Dictionaries

## app/src/main/assets/ime/dict/latinime/main_en.dict

English main dictionary for the AOSP LatinIME engine (binary format version 202,
header: `dictionary=main:en`, `version=54`, date 1414726273).

Source: AOSP LatinIME `java/res/raw/main_en.dict`, taken from the LineageOS mirror
https://github.com/LineageOS/android_packages_inputmethods_LatinIME (branch lineage-24.0,
commit 3d1504ff8e94), byte-identical to the AOSP file.
SHA-256: 581e0a428fff00d4ac574866596d6de9408bb76d1ce9626e34c887113713253f

Copyright The Android Open Source Project, licensed under the Apache License, Version 2.0.
The dictionary has single words, whitelist shortcuts ("im" -> "I'm") and offensive-word
flags, but no word pairs, so it can't predict the next word by itself.

If this file changes, bump `DictVersion` in `LatinLanguageProvider.kt`.
