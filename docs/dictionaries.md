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

The app copies the dictionaries out again after every update, so nothing has to be bumped when one changes.

## hinglish.dict, hinglish_spellings.dict and names.dict (same folder)

Built by `python3 tools/hinglish/build.py` from the word lists in `tools/hinglish`. Never edit them by hand; CI checks
that they match the lists.

- **hinglish.dict:** Hinglish words that may be suggested, in their usual one or two spellings.
- **hinglish_spellings.dict:** further spellings (`sahii`, `kardiya`, `dikhaana`). They are recognised when somebody
  types them, but never suggested. Every entry hides a possible typing mistake, so don't add spellings freely.
- **names.dict:** Indian names and places, apps, brands and modern English words.

The lists were written by hand, except `from-dataset.txt`: spellings from the training part of Google's Hinglish-TOP
dataset (Apache License 2.0). Its human-written test part is only used by `tools/hinglish/exam.py`.

`SuggestionEngine` asks all dictionaries for every word. The words before the typed one decide which language gets
the benefit of the doubt, see `guessLanguage`.
