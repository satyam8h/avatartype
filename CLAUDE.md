# Avatartype: notes for Claude

Avatartype is the owner's own Android keyboard (GitHub: satyam8h, public repo since 25 Dec 2026, made public so
that GitHub Actions is free). The goal is
to feel as smooth as Gboard and to beat Gboard and SwiftKey at clipboard, code typing and
privacy. The plan and to-do list are in `docs/PLAN.md`. Keep it updated when work lands.

## Where the code comes from

- Forked from FlorisBoard **v0.6.0-alpha02** (upstream commit `0ea0481c`, Jan 2026), the last
  release before upstream's "keyboard3" rewrite. Upstream `main` has glide typing switched off
  and is mid-rewrite, so don't merge it wholesale. Cherry-pick individual fixes instead.
  Remote `upstream` = https://github.com/florisboard/florisboard.
- The app ID is `com.avatartype.keyboard` (`.debug` for dev builds). Kotlin packages keep the
  upstream namespace `dev.patrickgold.florisboard` **on purpose**. Don't rename packages: it
  would break cherry-picks from upstream.
- Don't open issues or PRs upstream with AI-written code or text. FlorisBoard's AI policy
  forbids it. Using their Apache-2.0 code in this fork is fine.

## License rules (Apache-2.0)

- Keep every existing license header and the LICENSE and NOTICE files.
- When you change a file that came from FlorisBoard, add one line near the top:
  `Modified by Avatartype (2026): <what changed>`. In Kotlin/KTS put it inside the header
  comment, in XML use an XML comment, in YAML or .properties use `#`. Add it only once per
  file; on later changes, extend that line.
- New Avatartype files get the header
  `Copyright (C) 2026 The Avatartype authors. All rights reserved.`
- Only bring in code under Apache-2.0, MIT, BSD or a similar permissive license.
  **No GPL code**: HeliBoard and OpenBoard are GPL-3.0. Original AOSP LatinIME files are
  Apache-2.0 and fine. FUTO Keyboard's license does not allow reuse.
- One exception, approved by the owner on 23 Dec 2026: the **FUTO Swipe model weights** (their own
  license, separate from the keyboard app). They need a visible "FUTO Swipe" credit in Settings.
  FUTO's swipe-library code is GPL, so ours is written from scratch.

## Privacy promise

- The app has **no INTERNET permission**. Don't add it, or a dependency that brings it in,
  without the owner's explicit OK. Large models or data packs must not quietly add network access.

## Building and testing

- The app can also be built in Claude's workspace, without GitHub: `tools/build-here.sh` (needs network access; no emulator
  test). Useful to find compile errors before a CI run, or when Actions is not available.
- CI builds it: `.github/workflows/android.yml` runs on every push to
  `main`, builds the `dev` build type and publishes it as the GitHub release **dev-latest**. After
  pushing, check that the Actions run is green (`gh api repos/satyam8h/avatartype/actions/runs`).
- The `dev` build type is optimised like a release (R8, not debuggable) but keeps the `.debug` app ID
  and the dev key, so it updates the owner's installed app. Never publish a `debug` build to the
  owner: it is about five times slower per key press. Anything reached by reflection or JNI needs a
  keep rule, and breaks only in the optimised build.
- For risky changes push to a `stage/<name>` branch first. CI then also runs
  `tools/smoke-test/run.sh` on an emulator (install over dev-latest, type, clips survive) and prints
  screenshots into the log as base64. `[reuse-apk]` in the commit message repeats only the test.
  The emulator test costs about 40 Actions minutes and runs only when the push changes risky paths (keys, editor,
  clipboard, suggestions, native engine, schemas, manifest, build, the test); `[emulator]` forces it, `[no-emulator]`
  skips it. When the repo was private, the monthly Actions minutes ran out (25 Dec 2026); public repos have no limit.
- The repo is public: never commit secrets, the owner's own typing, chats, swipes or anything else personal.
  Workflow artifacts don't work (account storage is full), so the APK travels in a draft release,
  `stage-test-<branch>`. Delete it when the stage is done.
- Toolchain (from upstream): JDK 17, Gradle wrapper, NDK 26.1, CMake 4.0.2, Rust for
  `lib/native` (currently a placeholder crate).
- Dev builds are signed with `app/avatartype-dev.keystore`. It is committed on purpose, so
  updates install over each other. Never use the dev key for the Play Store. Releases: `.github/workflows/release.yml`,
  `docs/release.md`. The owner makes the release key and puts it into GitHub's secrets: never ask for it or its password.
- After changing NOTICE run `tools/make-credits.sh`. `data_extraction_rules.xml` lists what Android may back up: clipboard,
  learned words, voice and photo must stay out; the emulator test looks into a real backup.

## Saved clips

- Clipboard databases must never be deleted by an update. No `fallbackToDestructiveMigration`.
  `DatabaseKeeper` moves a database this build can't read to `no_backup/kept-databases`.
- Text clips over 20,000 characters are kept in `no_backup/clip-texts` (`ClipTextStorage`); the row keeps the start,
  `text_file` and `text_length`. Use `ClipboardItem.fullText` wherever the whole text is needed (paste, system
  clipboard, backup), never `text`. Files no row uses are deleted by `ClipboardManager.deleteUnusedTextFiles`.
- Pastes over 8,000 characters go in pieces and wait for the app every 64,000 (`EditorInstance.commitPastedText`), or
  Android drops the rest without an error. The gate is checked in the emulator test with the paste check
  (`PasteCheckActivity`, its own process, which starts nothing of the keyboard).
- `ClipSearch` holds the modes in which the letter keys type into the suggestion bar (search, snippets, naming a clip).
  A clip with a `snippet_name` is always pinned; copying the same text again must keep its name.
- When the database changes: raise the version, add a migration, add the old version to the
  readable set, commit the schema JSON. `tools/check-db-schemas.py` checks this in CI.

## Suggestion engine

- The AOSP LatinIME C++ engine lives in `libnative/latinime` and is built as
  `libavatartype_latinime.so` (second target of `lib/native/src/main/rust/CMakeLists.txt`).
- Java glue is in `lib/native/src/main/java`. The `com.android.inputmethod.*` class names, native
  method signatures and `WordInputEventForPersonalization` field names are fixed by the engine's
  `RegisterNatives` tables: don't rename or change them, or the library won't load.
  `com.avatartype.latinime.SuggestionEngine` is the API the app uses
  (`ime/nlp/latin/LatinLanguageProvider.kt`).
- Dictionaries: English (AOSP version 54), Hinglish, further Hinglish spellings, names; see `docs/dictionaries.md`.
  Change the lists in `tools/hinglish`, run `build.py`, commit both. Word pairs are in
  `next_words.bin` (`tools/nextword/build.py`, needs three datasets, so CI can't rebuild it).
- What the user types is learned by `PersonalWords`; `TypedText` decides what counts as typed. Learn only finished text,
  never in private fields, and keep counts only, never sentences. The file stays in `no_backup`. Changing its format
  needs a reader for the old one. `LearnTest.java` holds these rules.
- Nothing in the app may read dictionaries or learned words before the first unlock after a restart (direct boot).
- `tools/hinglish/exam.py` is the 2A gate. Never add the words it missed one by one: fix the cause, then draw new words.
- Test engine or glue changes on the desktop first, it takes seconds instead of a 10-minute CI
  build: `tools/latinime-hosttest/run.sh`.
- `tools/scoreboard/run.sh` scores English and Hinglish suggestions (20 seconds). CI fails if a score
  drops below `baseline.tsv`; after a real improvement run it with `--update` and commit the file. Don't
  tune for it by copying its word lists into a dictionary. Gates use fresh lists.

## Autocorrect

- A wrong correction is worse than none. `SuggestionEngine.findAutocorrection` decides; the limits come from the
  autocorrect part of `tools/scoreboard`, which types with simulated inaccurate fingers. Damaged correct words must stay
  under 1 in 100 on fresh text, also on chat short forms.
- `short_forms.dict` holds what must never be corrected ("krna", "tmrw"), generated by `tools/hinglish/build.py`.
- The correction is made from the word at the cursor, never from what the bar shows: the bar may be a letter behind.
  Space may wait for the engine for at most 80 ms (`LatinLanguageProvider.autocorrect`) and never for loading.
- `Taps` keeps finger positions only for the current word and only in memory. Never save or log them. `TapHabit` saves
  averages per key, nothing else.
- Which key a tap belongs to is decided in `TextKeyboardLayout.keyAimedAt` (learned borders, space reaching upwards). The
  middle of a key must always type that key. Tune this and the autocorrect limits with the real taps in
  `tools/scoreboard/data/real-taps.tsv`, not with made-up fingers.
- `CorrectionList` holds single words and is off by default. Never fill it in private fields or without the switch.
- No corrections in single-line fields that don't ask for them, inside addresses, or for words typed with a capital in
  the middle of a sentence.

## Fields that ask for no suggestions

- `SearchFields` decides. Browsers put the flag on their address bar and on page fields with autocomplete off (Google's search
  box): words are offered there, but nothing is corrected, learned, turned into Hindi or given a space by itself.
  Elsewhere the flag is obeyed. In the middle of an address ("www.flipk") nothing is suggested.
- Chrome completes addresses by itself while typing; the browser part of the emulator test (`[browser]` runs only that)
  checks that this doesn't mix up letters.

## Hindi script

- `HindiScript` converts, `HindiTyping` keeps it loaded and remembers picks. It uses the path of autocorrect: space, punctuation, a
  swipe or Enter replaces the word, backspace right after it brings the Latin letters back (`keepLatin`). Off by default.
- `finalizeComposingText` has to expect exactly what the app will report (nothing being composed). A wrong expectation drops
  the queue and mixes up letters in fast typing; Hindi shows it at once, because every word is replaced.
- In this mode the English engine is out: no autocorrect, no learning from Hindi text, no automatic capitals.
- Not in passwords, addresses or code (`EditorInstance.isHindiAllowed`), but in single-line fields such as searches.
- A send button of the app itself can't be noticed in time: the last word stays in Latin letters unless a space came after it.
- `tools/hindi/data/chat-exam.tsv` and Dakshina's test files are exams: never tune on them, never add their misses by hand.
  Tune with `chat-dev.tsv`. Dakshina's licence is share-alike: keep it out of the model and the repository.

## Voice typing

- See `docs/voice.md`. The voice pack is not in the app and the app must not download it: no INTERNET permission. Don't add
  onnxruntime, its library brings that permission and telemetry. CI's emulator test checks the permissions of the APK.
- Sound stays in memory and is dropped with its phrase. Never save or log it, or the text that was heard.
- Text goes into the field only for finished phrases, on the main thread, and only while `dictation` is still the same: words
  must never land in the next field. What was heard is not learned as typed.
- `VoiceSession` and `HindiToLatin` have no Android in them, so test them with `tools/voice/run.sh` first.
- `libavatartype_voice_dot.so` uses instructions that older 64-bit phones lack; `VoiceEngine.hasDotProduct` decides.

## Swipe typing

- `libnative/swipe`: `encoder.cpp` runs FUTO's network, `word_search.cpp` finds words of the dictionaries that fit. Own code; never
  look at or copy FUTO's swipe library (GPL). It is part of `libavatartype_latinime.so`, because it reads the engine's dictionaries.
- `SuggestionEngine.swipe` weighs path, frequency, context and habit. Its weights were tuned on the dev part of FUTO's swipes;
  never tune on the test part. `tools/swipe/run.sh` checks 784 real swipes in CI.
- `encoder.bin` is made by `tools/swipe/convert.py`. The licence needs: the "Powered by FUTO Swipe" line in the settings, the
  licence text in the app, and the note in NOTICE that the weights were modified. Never remove them while the model is in the app.
- A path is measured on the area of the three letter rows (`GlideTypingManager.pathOf`), the way the network was trained.
- After a swiped word the bar shows the other words that fit (`LatinLanguageProvider.lastSwipe`), and it is never autocorrected.
- `SwipeCheck` gives finger paths to the Swipe check screen only while a check runs. Never save or log paths anywhere else.
- Sums in `encoder.cpp` are compiled with `-ffast-math`: no infinities or NaN may appear, see `sigmoid`.

## Suggestion bar

- `CandidatesRow.kt`: the word under the finger is fixed when it is touched. Never look it up again by its position when
  the finger lifts: the list may have changed. The three places stay where they are, even when empty.
- `NlpManager`: requests are numbered, only the newest is worked out. Whether the toolbar shows is a saved setting, so
  write it only when it changes, never on every letter.

## Typing Lab

- `ime/lab/TypingLab.kt` measures delays on the owner's phone (Settings > Other > Devtools > Typing Lab).
  It must never look at which keys were pressed. When key drawing or touch handling is rewritten, keep
  its hooks: key down handled, key lifted, letter sent, tap read as swipe, suggestions ready.

## Key drawing and touch

- `KeySurface.kt` draws all keys and the key bubble on one surface. `key.isPressed` and the bubble may only be
  read while drawing: reading them in a composable brings back a full rebuild on every key press.
- Touches are handled directly in `TextKeyboardLayout`, on the main thread. No queue, no `runBlocking`, and no
  lock that is held while something loads, on the way from finger to letter.
- The bubble stays fully above its key: the owner's thumb covers the key. Its place is worked out in `KeySurface.drawBubble`.
- The bubble's fade lives in `KeySurface` (`PopupUiController.leavingBubble`); its alpha is only read while drawing.
- Vibration and sound run on their own thread in `InputFeedbackController`. `EmojiPanelCache` checks in the background
  which emojis the phone can show: never do that work while composing.
- Theme styles for drawn keys come from `SnyggStyleResolver`. The long-press popup is still made of composables.

## Keyboard photo

- `PhotoBackground` keeps a clean copy, the settings and the finished picture. Position, brightness and blur are worked into
  the finished picture on "Apply", never while the keyboard draws. Every copy, also in the theme cache, goes on removal.
- `KeyboardPhotoScreen` and the finished picture both use `PhotoAdjustment.crop` and `PhotoBlur`, so the preview is right.

## Owner

- Works from an Android phone and tests by installing the dev-latest APK.
- Wants blunt, honest assessments, including what won't work.
