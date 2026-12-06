# Avatartype: notes for Claude

Avatartype is the owner's own Android keyboard (GitHub: nobody8h, private repo). The goal is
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

## Privacy promise

- The app has **no INTERNET permission**. Don't add it, or a dependency that brings it in,
  without the owner's explicit OK. Large models or data packs must not quietly add network access.

## Building and testing

- Claude's cloud workspace cannot reach Google Maven or the Android SDK downloads, so it
  cannot build the app. CI builds it: `.github/workflows/android.yml` runs on every push to
  `main`, builds the debug APK and publishes it as the GitHub release **dev-latest**. After
  pushing, check that the Actions run is green (`gh api repos/nobody8h/avatartype/actions/runs`).
- Toolchain (from upstream): JDK 17, Gradle wrapper, NDK 26.1, CMake 4.0.2, Rust for
  `lib/native` (currently a placeholder crate).
- Dev builds are signed with `app/avatartype-dev.keystore`. It is committed on purpose, so
  updates install over each other. Release signing is not set up. Never use the dev key
  for the Play Store.

## Suggestion engine

- The AOSP LatinIME C++ engine lives in `libnative/latinime` and is built as
  `libavatartype_latinime.so` (second target of `lib/native/src/main/rust/CMakeLists.txt`).
- Java glue is in `lib/native/src/main/java`. The `com.android.inputmethod.*` class names, native
  method signatures and `WordInputEventForPersonalization` field names are fixed by the engine's
  `RegisterNatives` tables: don't rename or change them, or the library won't load.
  `com.avatartype.latinime.SuggestionEngine` is the API the app uses
  (`ime/nlp/latin/LatinLanguageProvider.kt`).
- English dictionary: `app/src/main/assets/ime/dict/latinime/main_en.dict` (AOSP version 54,
  see `docs/dictionaries.md`). It has no word-pair data, so next-word prediction needs another
  source (e.g. learning from the user). Bump `DictVersion` in `LatinLanguageProvider` if it changes.
- Test engine or glue changes on the desktop first, it takes seconds instead of a 10-minute CI
  build: `tools/latinime-hosttest/run.sh` (needs CMake >= 4, e.g. `pip install cmake`).

## Owner

- Works from an Android phone and tests by installing the dev-latest APK.
- Wants blunt, honest assessments, including what won't work.
