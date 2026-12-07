# Avatartype: build plan

Version 2, 6 December 2026 (updated after Phase 2, session 1). Copyright (C) 2026 The Avatartype authors. All rights reserved.

## Status

- Phase 0 done. Phase 2 moved ahead of Phase 1 at the owner's request.
- Phase 2, session 1 done: English word suggestions and spell checking from the AOSP engine.
- Owner requests (7 Dec): Gboard-sized emojis; "Keyboard photo" (own picture as background) in Settings > Theme.
- Owner requests (7 Dec, round 2): smoother emoji scrolling (Compose text instead of per-cell Android views); Gboard-like key bubble with app-icon rounded corners; resize no longer re-lays-out the keyboard on every drag step (scaled preview, real layout on release). Shipped in dev build 01f536f; not yet confirmed on a device.
- Next: Phase 2, session 2 (autocorrect).

## The goal

Typing should feel as smooth as Gboard. Avatartype should clearly beat Gboard and SwiftKey at three things:

1. **Clipboard and code:** copy and paste any amount of text, keep it, find it again, and type code without fighting the keyboard.
2. **Privacy:** no internet access at all, so nothing you type can leave the phone.
3. **Control:** layouts, themes, floating mode, gestures.

Android only. iPhone keyboards are too restricted to compete on these points.

## Where we start: the honest state of the base

Avatartype is FlorisBoard v0.6.0-alpha02 (January 2026), rebranded. That is the last FlorisBoard release before their engine rewrite. On their newest code, swipe typing is switched off.

**Already there**
- 76 letter layouts, including Hindi, plus symbol and number layouts
- Swipe (glide) typing, basic, English word list only
- Clipboard history for text and images, with pinning
- Floating and resizable keyboard, one-handed (compact) mode
- Themes and a theme editor, emoji panel
- Space-bar and delete-key swipe gestures; keys for arrows, select, copy and paste, undo and redo
- No internet permission

**Missing** (as found in FlorisBoard; see Phase 2 for what's been added since)
- Autocorrect and word suggestions. There were none at all: the code returned an empty list.
- Spell checking: placeholder only
- Next-word prediction
- Voice typing: the mic key only switches to another voice keyboard
- GIFs, stickers, translation, handwriting

**Problems found in the code (to fix in Phase 1)**
- Clipboard history is **off by default** and keeps only 20 items.
- The clipboard database uses `fallbackToDestructiveMigration()`, so a future app update that changes the database would **delete all saved clips, pinned ones included**.
- The whole clipboard history, full text of every clip, is loaded into memory at once.
- Pasting sends the entire text to the app in one call. That's fine for normal code, but risky for very large pastes.
- The keyboard's own Copy button reads the selected text through the keyboard-to-app connection instead of asking the app to copy it.
- After a swiped word, the "phantom space" logic can put a space in front of pasted text, which is bad for code.
- The manifest points Android 12+ backup rules (`dataExtractionRules`) at a file written in the old backup-rules format. Needs checking.
- The swipe-typing word list (`assets/ime/dict/data.json`, about 50,000 English words) has no documented source. Replace it before release.

## Phase 0: take over the code ✅ done (6 Dec 2026)

- Private repo `nobody8h/avatartype` with FlorisBoard's full history up to v0.6.0-alpha02
- Rebranded: app ID `com.avatartype.keyboard`, name, placeholder icon, links, crash reports
- Backported FlorisBoard's fix for very long clips crashing the clipboard view (#3303)
- Every push to `main` builds an installable dev APK (Releases → **dev-latest**)
- Apache-2.0 housekeeping: NOTICE file, "Modified by Avatartype" notes in changed files

## Phase 1: clipboard and code mode (the reason you switch to SwiftKey)

**Clipboard**
1. History on by default, limit 500 items (adjustable, or unlimited), pinned clips never expire.
2. Replace the destructive database migration with real migrations, so updates never delete clips. File: `ime/clipboard/provider/ClipboardDatabase.kt`.
3. Large clips: store text over about 256 KB in a private file. The database keeps a preview and the size, and the history list loads previews only. Files: `ClipboardManager.kt`, `ClipboardDatabase.kt`.
4. Paste in chunks, for example 16,000 characters at a time inside one batch edit, so huge pastes can't hit Android's 1 MB transfer limit. Show "Pasted 48,213 characters". Files: `ime/editor/EditorInstance.kt` (`commitClipboardItem`) and `AbstractEditorInstance.kt`.
5. The keyboard's Copy and Cut buttons ask the app itself to copy (`performContextMenuAction(android.R.id.copy)`). The history then picks the text up from the system clipboard, with no size limit from the keyboard side.
6. Never add a phantom space in front of pasted text.
7. Search in clipboard history; show the size of each clip (words and lines).
8. Snippets: give a pinned clip a name and insert it from a smartbar button.
9. Sensitive clips (passwords copied on Android 13+) are deleted after 60 seconds by default.

**Code mode**
1. A scrollable code row: Tab, `{ } [ ] ( ) < > ; : = " ' \` / \ | & _ - $ # ! ?`
2. Arrow keys, Home and End, undo and redo, select all. The key codes already exist in `ime/text/key/KeyCode.kt`.
3. In code mode, turn off auto-capitalisation, auto-space and (later) autocorrect.
4. Code mode switches on by itself in fields that ask for no suggestions, and per app (Termux, Acode and similar).
5. Optional auto-closing of brackets and quotes.

**Test before calling Phase 1 done:** copy and paste 2,000-word, 50,000-character and 500,000-character code blocks in Chrome, the GitHub app, Termux, Acode and WhatsApp. Compare with Gboard and SwiftKey. Phase 1 is done when you stop switching to SwiftKey.

## Phase 2: the typing brain (the hard 80%)

1. ✅ Add the AOSP LatinIME suggestion engine (C++, Apache-2.0), which Gboard grew out of. Done in session 1: the Android 16 QPR2 sources from FlorisBoard's branch `feat/add-latinime-word-prediction` are built as `libavatartype_latinime.so`, with Java glue ported from AOSP (never from HeliBoard or OpenBoard, which are GPL).
2. Dictionaries: ✅ AOSP English main dictionary (version 54). Still to do: Hindi and Hinglish. The AOSP dictionary has no word-pair data.
3. ✅ `ime/nlp/latin/LatinLanguageProvider.kt` returns real suggestions and spell checks (English only).
   - Still rough: typo correction uses estimated QWERTY key positions, not your real touch points, and the typed word isn't offered when it's not in the dictionary.
4. Autocorrect rules: confidence thresholds, undo with backspace, never correct inside code mode, URLs or email addresses.
5. Learn your words and phrases on the phone only. This is also how next-word prediction will work, because the AOSP dictionary has no word-pair data.
6. Swipe typing: feed it from the same dictionaries, improve scoring, and test with recorded swipes.
7. Measure everything: time from key press to letter, suggestion time (target under 20 ms), memory use. Desktop measurement: about 2 ms per suggestion lookup (`tools/latinime-hosttest/run.sh`).

**Blunt expectation:** with the AOSP engine we can get close to Gboard on common English typing. Matching Gboard's swipe accuracy is not guaranteed. Google has years of data from billions of users.

## Phase 3: extras that make it "far better"

- Offline voice typing (for example whisper.cpp)
- Hindi and Hinglish transliteration (type "namaste" to get नमस्ते)
- Optional on-device writing tools with a small language model (rewrite, fix grammar)
- Polish: haptics, key sounds, themes, floating mode

No internet permission means large models must ship with the app, or come in some way that doesn't add network access to the keyboard. Check how Google Play asset packs behave before deciding.

## Phase 4: launch on Google Play

- Name check: no app called "Avatartype" turned up in a quick search, but "Avatar Keyboard" exists on iOS and "Avatar" is a heavily used word. Do a proper trademark check, then commission a real icon.
- Release signing through Play App Signing, with a new key that is never the dev key
- Privacy policy at a public web address (draft: `PRIVACY.md`); Data safety form: "no data collected"
- New personal Play developer accounts must run a closed test with at least 12 testers opted in for 14 days in a row before going public. Plan that time in.
- Apache-2.0: LICENSE and NOTICE shown in the app (About screen), modified-file notes kept

## Rules for every change

- No GPL code. Apache-2.0, MIT and BSD only.
- No internet permission without an explicit decision.
- Every change builds green on GitHub Actions before you test it on your phone.
- Changed FlorisBoard files get a "Modified by Avatartype" line.

## Risks

- **Typing quality** is where Gboard is strongest. It's the biggest risk, and it's Phase 2's job.
- **The base is an alpha.** Expect some upstream bugs; fix them as they show up.
- **We own the engine now.** FlorisBoard's future work is built on their new engine and won't merge cleanly, so fixes come over one at a time.
- **AI-written code needs real-phone testing.** Each feature gets a written test list, run on your phone before moving on.

## Next steps

1. Install the dev APK, type in English for a day, and note where suggestions feel wrong or slow compared with Gboard.
2. Next session (Phase 2, session 2): autocorrect on space, undo with backspace, show the typed word, use real touch positions.
3. Then Phase 1 (clipboard and code mode).
