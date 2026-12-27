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
flags, but no word pairs. Those come from next_words.bin and from what the user types.

The app copies the dictionaries out again after every update, so nothing has to be bumped when one changes.

## hinglish.dict, hinglish_spellings.dict and names.dict (same folder)

Built by `python3 tools/hinglish/build.py` from the word lists in `tools/hinglish`. Never edit them by hand; CI checks
that they match the lists.

- **hinglish.dict:** Hinglish words that may be suggested, in their usual one or two spellings.
- **hinglish_spellings.dict:** further spellings (`sahii`, `kardiya`, `dikhaana`). They are recognised when somebody
  types them, but never suggested. Every entry hides a possible typing mistake, so don't add spellings freely.
- **short_forms.dict:** common words without some vowels (`krna`, `hmesha`) and chat abbreviations (`tmrw`, `btw`). They
  are not suggested and not treated as known words, but autocorrect leaves them alone.
- **names.dict:** Indian names and places, apps, brands and modern English words.

The lists were written by hand, except `from-dataset.txt`: spellings from the training part of Google's Hinglish-TOP
dataset (Apache License 2.0). Its human-written test part is only used by `tools/hinglish/exam.py`.

`SuggestionEngine` asks all dictionaries for every word. The words before the typed one decide which language gets
the benefit of the doubt, see `guessLanguage`.

## next_words.bin (same folder)

Which word follows which, for English and Hinglish: what next-word suggestions know before they have learned anything.
Counts only, no sentences. Built by `tools/nextword/build.py` from

- `english-phrases.txt` and `hinglish-phrases.txt`: everyday chat phrases, written by hand for this project,
- Synthetic-Persona-Chat (commit 1f367a0f05d3) and Taskmaster 1 and 2 (commit d92cb6af3005), Google, CC BY 4.0,
- the training parts of Hinglish-TOP (commit fdd3998a6573), Google, Apache License 2.0.

The datasets aren't in this repository (1 GB), so CI can't rebuild the file: clone them into one folder, set `DATASETS` and
commit the result. CC BY asks for a credit that users can see, so NOTICE has to be shown in the app before a release.
The datasets are talks with assistants and about hobbies; their favourite topics are turned down (`ASSISTANT`).

## hindi.bin (same folder)

Turns Latin letters into Hindi script (`HindiScript.java`). 3.4 MB, 1.7 MB in the APK. Holds how each Hindi letter tends to
be spelled, 148,000 words with their frequency, 300,000 word pairs, and 16,000 spellings that don't follow the rules.
Counts and single words only, no sentences. Built by `tools/hindi/count.sh DATA`, then `tools/hindi/build.py DATA --align`, from

- Aksharantar (AI4Bharat, commit e418c1fc928d): 1.14 million word pairs. Mined pairs are CC0, hand-made ones CC BY 4.0.
  **Left out:** the rows from "Dakshina" (CC BY-SA, share-alike, doesn't fit the app) and "Existing" (origin not named),
- GlotCC (commit 9ad140b6be3a): word and pair counts from 1.6 GB of Hindi web text. The packaging is CC0, the text itself comes
  from Common Crawl, so only counts are used. Sentences with "I" and "you" count more, they are closest to chats,
- `chat-spellings.tsv`: everyday words and how people write them in chats, written by hand for this project.

The data isn't in this repository (4 GB), so CI can't rebuild the file. CI runs `tools/hindi/run.sh` instead.
Google's Dakshina dataset is only an exam (`run.sh FILE`); nothing from it may get into the app.

## hindi_latin.tsv (same folder)

How voice typing writes Hindi words in Latin letters (`HindiToLatin.java`), 1.5 MB, 0.4 MB in the APK. Lines "Hindi TAB Latin"; "~" and
"^" stand before the sound and the consonants of English words, "=" before English words that are found letter by letter.
Built by `tools/voice/romans.py` from this project's word lists, Aksharantar (without "Dakshina" and "Existing") and the
counts of GlotCC. CI can't rebuild it.

## What is learned from the user

`PersonalWords` keeps counts of words, of word pairs and of three words in a row, never sentences, in
`no_backup/learned/words.txt` (at most 6,000 words and 25,000 pairs; old habits fade). `TypedText` decides what counts as
typed: only finished words, when the text is sent or the field closes; nothing pasted, deleted, or typed in password,
number, address and no-suggestion fields or in incognito mode. Words with digits are never learned. A new word needs
two uses, one that looks like a slip five. Tests: `tools/latinime-hosttest/LearnTest.java`.

In Hindi script mode `HindiChoices` keeps which word was picked for a spelling when it wasn't the first suggestion, in
`no_backup/learned/hindi.txt` (at most 2,000 spellings). Same rules: never in private fields, deleted by "Forget learned words".
