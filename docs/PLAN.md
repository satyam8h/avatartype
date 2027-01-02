# Avatartype: build plan

Version 3, 23 December 2026 (new roadmap, stages 0A and 0B done). Copyright (C) 2026 The Avatartype authors. All rights reserved.

## Status

- **Current work follows the roadmap below** (stages 0A to 7C, agreed 23 Dec 2026). The older "Phase 0 to 4" sections further down are kept for their technical detail only.
- Stage 0A done: optimised dev build, clipboard databases are never deleted, emulator smoke test.
- Fixed 2 Jan 2027, not yet confirmed on the owner's phone: no suggestions in Chrome's address bar and Google's search box. Both ask
  for none; words are now offered there, without autocorrect or learning (`SearchFields`).
- Words in the suggestion bar are 17sp instead of 14sp (Gboard: about 19), long ones shrink to fit. Key letters stay 22sp, the
  owner wants only the words larger. Not yet confirmed on the owner's phone.
- Open: abbreviations come first too often ("wor" gives WOR, "ma" gives MA; 22 of 415 word beginnings).
- Done before the roadmap: rebranding and CI; English suggestions and spell checking from the AOSP engine; Gboard-sized emojis; "Keyboard photo" theme; smoother emoji scrolling, key bubble and resizing (build 01f536f, not yet confirmed on a device).
- Stage 0B done: Typing Lab (Settings > Other > Devtools > Typing Lab) and `tools/scoreboard`, checked in CI.
- Stage 1A built, not yet confirmed on the owner's phone: keys and key bubble drawn on one surface, touches handled
  directly without a queue, no lock held by dictionary loading while typing. Looks the same as before, pixel for pixel.
- Fixed with 1A: the keyboard could start without any keys (layout looked up before the extension list was ready).
- Stage 1B built, not yet confirmed on the owner's phone: bubble stays a moment and fades out; crisp click vibration by
  default; feedback on its own thread; emoji panel prepared in the background; colour schemes no longer recalculated
  whenever Shift changes. Not measured: how the phone's vibration motor feels, and how opening feels.
- Key bubble moved, not yet confirmed on the owner's phone: it sits fully above the key (gap 10% of the key's height, set in
  Devtools > Letter popup distance), is 1.35 key heights large, has no dots, and isn't cut off at the right edge.
- Stage 2A built, not yet confirmed on the owner's phone: Hinglish, names and modern words are suggested together with
  English, without switching. **Gate passed on paper: 93.7%** of 300 unseen Hinglish words recognised (second draw; the
  first draw gave 88.7% before the spelling rules). The exam is about alarms, weather, music and messages, so the
  owner's own chats are still the real test.
- English cost of 2A: 0.1 to 0.4 points on the scoreboard, 0.4 to 0.6 on 150 unseen sentences, mostly at the start of
  a sentence, where the language isn't known yet ("tere" or "there"?). Won back by 2B.
- Stage 2B built, not yet confirmed on the owner's phone: next-word suggestions from day one (`next_words.bin`), and the
  keyboard learns new words, word pairs, capitals, preferred spellings (nhi or nahi) and the owner's mix of languages.
  Counts only, on the phone only, not in backups. Holding a suggestion removes the word; Settings > Typing can switch
  learning off and delete everything. Unseen human Hinglish sentences: right next word among three 0 to 38%, first
  suggestion fixes a typo 56 to 62%, taps saved 20 to 38%; the same for English: 0 to 18%, 72 to 74%, 26 to 35%. Those
  sentences are orders to an assistant, so real chats will differ.
- Fixed with 2B: after a phone restart suggestions could stay off if the keyboard was started before the first unlock.
- Stage 2C built, not yet confirmed on the owner's phone: three fixed places with the best word in the middle (the old
  scrolling bar is still in the settings), a tap always gives the word that was touched, no flipping to the toolbar in
  the middle of a sentence, unknown words are offered as typed ("Vrantiko") and one tap makes them known, a touch gives
  the same feedback as a key, removing a word takes a longer hold (0.7 s).
- Stage 3A built, not yet confirmed on the owner's phone: the engine gets the real tap positions; clear mistakes are
  corrected on space and punctuation, backspace right after it takes the correction back, and a word taken back and
  sent is learned. The bar shows in bold what will replace the word. **Gate passed on paper** (unseen text, simulated
  inaccurate fingers, damaged words per 100 correct ones): Hinglish 0.32, English 0.12 and 0.00, chat short forms 0.47.
  It fixes 56% of wrong words in Hinglish, 57 to 71% in English and a third in heavy short-form chat. The chat list was
  written by Claude, so real chats are still the real test.
- Stage 3B built, tuned with 38,000 real taps of 16 people (Google's TSI dataset, CC BY 4.0, copy in
  `tools/scoreboard/data/real-taps.tsv`). On people and sentences that were not used for tuning, wrong words after space
  went from 10.2% to 6.7%, and from 9.3% to 5.1% on the sentences those people really typed. Damaged correct words per
  100: Hinglish 0.23, English 0.12, chat short forms 0.78 (gate: under 1).
  - Key borders follow the learned thumb positions (`TapHabit.aimedAt`): a quarter to a third fewer wrong letters.
  - Space reaches 0.15 of a key into the row above: 1 in 10 real taps for space landed there. Now about 3 in 100.
  - Autocorrect limits loosened: it was far below its limit for damage. Price: slightly more wrong words become another
    wrong word (Hinglish 0.9% to 1.5% of the mistakes, chat short forms 1.7% to 3.2%).
  - Also: a typing check with fixed sentences for any keyboard and an optional list of corrections.
  - **Not covered by the dataset:** real Hinglish sentences typed by thumb (taps were real, sentences were composed), and
    the owner's own thumbs and phone. The owner's typing check against Gboard remains the final word on 3B.
- **Stage 4A tested, gate not passed, nothing shipped** (`tools/context-model/run.sh`). Next word in the top three, on
  sentences never trained on:

  | | English chat (synthetic) | Hinglish commands | Hinglish chat (scoreboard chat list, 746 words) |
  | --- | ---: | ---: | ---: |
  | The app today (word pairs and triples) | 63.7% | 39.8% | 20.4% |
  | 4-word n-gram on the same data | 70.1% | 56.3% | 21.7% |
  | Small neural model (6 words back, 2 million numbers, 2 rounds)* | 63.6% | 52.4% | n-gram −1.9 |
  | Neural model mixed with the n-gram* | 70.4% | 56.5% | n-gram +1.8 |

  \* measured on an earlier, slightly different sample of the same test parts.

  - FUTO's English language model is under the FUTO Source First License (non-commercial only) and can't be used.
  - The neural model doesn't beat a plain n-gram with this little data. Hinglish chat stays bad with every model: the only
    free Hinglish data is voice-assistant commands, and the tables weight those down on purpose. The gain on "Hinglish
    commands" is that domain, not chat; on chat the difference is within chance.
  - Worth doing later: 3-word context in the tables for English (+6 points, under 1 ms, a few MB), and 3-word context in
    what is learned from the owner's own typing, which is the only real Hinglish chat data there is. Less trimming of the
    current tables gives only +1 point for twice the size.
  - A model is only worth retrying with real Hinglish chat text that may be used (a permissive licence, or donated).
- **Stage 6B built and emulator-tested (25 Dec), not yet confirmed on the owner's phone:** code mode, clipboard search, snippets.
  In code editors and terminals (`CodeApps`: Termux, Acode, Pydroid, AndroidIDE and others) the number row becomes a code
  row (Tab ( ) { } [ ] ; = " / with more in their popups), and there are no automatic capitals, corrections or spaces after
  punctuation. Setting: Keyboard > "Code mode in code apps", on by default. The emulator has no code app, so the code row
  itself is only checked by building; the owner checks it in Termux. Still to do in 6B: arrow keys in code mode, optional
  closing brackets.
  - Snippets: hold a clip > "Name it" types a name into the suggestion bar; the clip is pinned (database version 6,
    `snippet_name`). Typing the name offers the text in the right place of the bar, picking it replaces the name. The
    Snippets button (in the toolbar where the floating window button was) lists all names. Unpinning takes the name away.
    A name with a space only works through the button. Not on the lock screen, not for sensitive clips.
  - Clipboard search: a search button on the clipboard screen; the letter keys then type into the search, the suggestion bar
    shows up to three clips that contain all its words, tapping one (or Enter) pastes it. No swiping during a search; it ends
    in a new field. Only the start of a clip kept in a file is searched.
- 25 Dec 2026: 5B and 6A together (489124ea) were built with `tools/build-here.sh` and sent to the owner. All desktop tests
  passed; the emulator test of this combination was still open at that time.
- **Stage 6A built, not yet confirmed on the owner's phone: clipboard.** Gate: a 500,000-character clip pasted into a field of
  another process arrives complete (emulator test with the paste check, Settings > Other > Devtools > Paste check).
  - Text clips over 20,000 characters are kept in a file; the database (version 5) keeps the start and the length. So no
    clip can be too big for the database, and the history in memory stays small.
  - Long pastes go in pieces of 8,000 characters and wait for the app every 64,000, with "Pasted N characters".
    No space is ever put in front of pasted text.
  - Copy and Cut on the keyboard ask the app to copy, so the keyboard never limits the size of a copy.
  - History is on by default, keeps 500 clips; sensitive clips (passwords) are deleted after 60 seconds. Each text clip
    shows its size.
  - **Not done in 6A: search and snippets.** Search needs typing into the keyboard's own search box, which the keyboard
    can't do yet; snippets need a way to name a clip. Both moved to 6B.
  - **Limit outside our control:** Android moves a copied text between apps in one message of at most about 1 MB. A copy
    much bigger than 500,000 characters can fail in the app that copies, before Avatartype sees it (Gboard too).
- Stage 4C built: the next-word tables and what is learned from the owner's typing also look three words back
  (`next_words.bin` version 3, 806 KB instead of 512 KB; files of version 2 still load). Next word in the top three on
  unseen text: English 63.7% to 66.0% (first place 44.9% to 48.0%), Hinglish 39.8% to 40.8%, Hinglish chat unchanged
  (20.4%). Own typing now counts less against the starter data, which keeps at least half the say once a context has
  starter data: learning 3,000 English chat sentences of other people used to drop the top three from 65.0% to 56.1%,
  now to 63.4%; learning 1,700 Hinglish sentences lifts it from 40.7% to 45.5% (was 43.3%). A habit still comes first
  after typing it once or twice.
- Fixed with 3A: about 50 common Hinglish words were unknown because English has the same letters as a rare name or
  abbreviation ("wo" and WO, "jana" and Jana).
- Keyboard photo built, not yet confirmed on the owner's phone: picking a photo opens "Adjust photo" (drag, pinch, brightness,
  blur, key visibility), it can be adjusted again later, removing it leaves no copy.
  One brightness slider at first, blur and keys behind "Advanced"; a new photo starts as bright as the letters allow. Pinching wasn't tested on the emulator.
- **Stage 5A built, not yet confirmed on the owner's phone: swipe typing.** It was switched off before (FlorisBoard hid it as
  unfinished). Path reading by the FUTO Swipe encoder, everything else is ours (`libnative/swipe`, `SuggestionEngine.swipe`).
  Words come from the same dictionaries as the suggestions, plus what was learned; the words before the swipe count too.
  **Gate passed on paper** (right word first / among four; gate 85 / 95):

  | | New | FlorisBoard's old way* |
  | --- | ---: | ---: |
  | 9,750 real English swipes, not used for tuning (FUTO's collection) | 90.0 / 95.1 | 72.1 / 83.8 |
  | 2,064 artificial swipes, everyday Hinglish sentences | 84.3 / 95.6 | 33.9 / 45.7 |

  \* `StatisticalGlideTypingClassifier`, ported to the desktop for this; measured without its app, so only roughly right.

  - **Hinglish swipes are artificial:** nobody has published real ones. Their sloppiness was set so that artificial English
    swipes score about like real ones (88.4 / 93.8 against 89.7 / 94.7). The language penalties were chosen on the same Hinglish
    sentences, so real numbers may be lower. Most Hinglish misses are another spelling (aaj or aj), which is learned with use.
  - The English swipes are Wikipedia sentences: 3.7% of the words are in no dictionary, mostly names.
  - One swipe takes about 5 ms on a computer. On the phone: see "Swipe finished to word typed" in the Typing Lab.
  - Model: 1.3 MB, run by our own code, no extra library. Until it is ready after the keyboard starts, a swipe types nothing (time: see 5B). `data.json` (word list without a known source) is gone.
  - The emulator test sometimes fails on "tomorow" or on fast typing, with and without 5A (also on 4C): space waits at most 80 ms
    for the engine, and the emulator's engine now and then takes 90 to 215 ms. Repeat the test before looking for a bug.
- **Stage 5B, first part built:** getting ready for swipes takes about a fifth of the time (750 to 155 ms on a computer: the
  dictionary is walked through once instead of searched for every word). Devtools > Swipe check shows 64 words to swipe, half
  Hinglish, and saves the finger paths to a file that `tools/swipe/SwipeTest` reads.
  **The owner's first check (25 Dec 2026, 64 words, one session):** right word first 95.3%, among four 98.4%. Misses: "subah"
  (path skips the a, read as "subh"), "she" (path only s to a), "bring" (read as "being": our mistake). 14 changes of the
  strength, letter, context and language settings were tried on his swipes, the dev swipes and artificial Hinglish: none beat the
  current ones on his swipes, differences elsewhere were tiny. **Nothing changed.** He swiped carefully (1.4 s per word), so
  fast swipes are untested. Open: a check at chat speed, taps read as swipes with two thumbs. His file is not in the repo.
- Before a release NOTICE must be shown in the app (the next-word data is CC BY 4.0 and needs a visible credit).
- Next: Typing Lab results from the owner's phone, 0B build against 1A build. The gate decides if 1A is done.
- Fixed with 1A: the Enter key kept the previous field's icon.

## Roadmap (23 Dec 2026)

Each phase ends when its gate passes on the owner's phone (Snapdragon 695, 120 Hz).

| Stage | Work | Gate for the phase |
| --- | --- | --- |
| 0A ✅ | Optimised build, clipboard data fix | Works for a full day; baseline numbers written down |
| 0B ✅ | Typing Lab screen (key delay, dropped frames, suggestion time); permanent English and Hinglish scoreboard | |
| 1A 🔨 | Draw all keys on one surface; handle touches directly, no queue or `runBlocking` | 95% of taps show on the next frame (8.3 ms); no dropped letters |
| 1B 🔨 | Key bubble, vibration, sound, emoji and opening polish | |
| 2A 🔨 | Hinglish dictionary with spelling variants; modern words, names, places | 90% of a fresh 300-word Hinglish list recognised |
| 2B 🔨 | Learn words and word pairs on the phone; next-word suggestions | |
| 2C 🔨 | Suggestion bar behaviour | |
| 3A 🔨 | Real tap positions, autocorrect on space, undo with backspace | Under 1 wrong correction per 100 correct words, English and Hinglish |
| 3B 🔨 | Tuning from real typing | Typing check: no more wrong words than Gboard |
| 4A ❌ | Test the FUTO context model; train a small Hinglish model | Clearly beats Phase 3 and adds under 20 ms, else not shipped |
| 4B | Run it on the phone | |
| 5A 🔨 | FUTO swipe encoder with our own search code; visible "FUTO Swipe" credit in Settings | Right word first in 85% of 200 swipes, top four in 95% |
| 5B 🔨 | Swipe tuning with the owner's swipes; quicker start | |
| 6A 🔨 | Clipboard: 500 clips, long clips in files, huge pastes | 500,000-character paste arrives complete |
| 6B 🔨 | Clipboard search and snippets; code mode | |
| 7A 🔨 | Offline Hinglish voice typing, see `docs/voice.md` | 10 people use it for a week |
| 7B | Hindi script conversion | |
| 7C 🔨 | Release preparation, see `docs/release.md` | |

**Hinglish comes before autocorrect on purpose.** Measured on 23 Dec: the engine knows 10 of 85 common Hinglish words and suggests "Lenin" for "lekin", so autocorrect would ruin correct words.

**Scoreboard:** see `tools/scoreboard/baseline.tsv`. Before stage 2A, English fixed 72.7% of typos with the first
suggestion and Hinglish 9.2%; 28.8% of correct Hinglish words were left alone.

**Phone baseline from the Typing Lab:** not measured yet. Fill in from the owner's first run.

**Baseline, build 01f536f against stage 0A** (emulator, 40 letters, third round): main thread 25.0 ms per key before, 5.2 ms after; whole app 58.8 ms before, 33.8 ms after. Only good for comparing builds, not for judging a real phone. APK size 43.7 MB before, 20.7 MB after.

**Stage 7C, code side (27 Dec 2026):** credits screen; release workflow with its own key (the owner has to make the key); checks for
permissions, app ID, key and page size. Two faults fixed: Android 12 and newer got backup rules in the old format, so clipboard
history could end up in the Google backup; `libfl_native.so` wasn't aligned to 16 KB, which Google Play refuses. Open: see the
list in `docs/release.md`.

**Stage 7A built and emulator-tested (27 Dec 2026, 0 failures), not yet tried on a real phone:** the mic key in the toolbar listens and types Hinglish, offline. Needs a
voice pack of 69 MB that is downloaded with the browser and picked in Settings > Typing > Voice typing. 12.2% of the words are
wrong on unseen spontaneous speech; English sentences are weak. Speed on a phone is unknown. Open: where people download the
pack from (owner decides), the gate (10 people for a week).

**Stage 7B built and emulator-tested (25 Dec 2026), not yet confirmed on the owner's phone:** Hindi script mode, switched with the "Hindi" button in
the toolbar or in Settings > Typing. Type "namaste", get नमस्ते on space; backspace takes it back; the bar shows other
meanings, longer words and next words; picks are remembered. The plan
has no gate for 7B, so the owner decides whether it is good enough.

| Unseen words | Right first | Among three |
| --- | ---: | ---: |
| Google's Dakshina sentences (Wikipedia, typed by people; 84,664 words) | 89.4% | 93.8% |
| Single words, no sentence around them (Dakshina, 2,500) | 75.5% | 89.5% |
| Chat sentences written by Claude (268 words) | 98.5% | 100% |

Two spellings of one word (हूँ and हूं) count as the same; letter for letter the first number is 87.1%. The chat list was
written by the same author as the spelling list, so real chats will be worse. Open: a word sent with the app's own send
button without a space stays in Latin letters; chat abbreviations such as "btw" become nonsense (backspace helps).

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
- Swipe (glide) typing, basic, English word list only, switched off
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
- ~~The clipboard database would delete all saved clips on some updates.~~ Fixed in stage 0A.
- The whole clipboard history, full text of every clip, is loaded into memory at once.
- Pasting sends the entire text to the app in one call. That's fine for normal code, but risky for very large pastes.
- The keyboard's own Copy button reads the selected text through the keyboard-to-app connection instead of asking the app to copy it.
- After a swiped word, the "phantom space" logic can put a space in front of pasted text, which is bad for code.
- The manifest points Android 12+ backup rules (`dataExtractionRules`) at a file written in the old backup-rules format. Needs checking.

## Phase 0: take over the code ✅ done (6 Dec 2026)

- Private repo `satyam8h/avatartype` with FlorisBoard's full history up to v0.6.0-alpha02
- Rebranded: app ID `com.avatartype.keyboard`, name, placeholder icon, links, crash reports
- Backported FlorisBoard's fix for very long clips crashing the clipboard view (#3303)
- Every push to `main` builds an installable dev APK (Releases → **dev-latest**)
- Apache-2.0 housekeeping: NOTICE file, "Modified by Avatartype" notes in changed files

## Phase 1: clipboard and code mode (the reason you switch to SwiftKey)

**Clipboard**
1. History on by default, limit 500 items (adjustable, or unlimited), pinned clips never expire.
2. ✅ Updates never delete clips (stage 0A). Add a migration whenever the database changes.
3. Large clips: store text over about 256 KB in a private file. The database keeps a preview and the size, and the history list loads previews only. Files: `ClipboardManager.kt`, `ClipboardDatabase.kt`.
4. Paste in chunks, for example 16,000 characters at a time inside one batch edit, so huge pastes can't hit Android's 1 MB transfer limit. Show "Pasted 48,213 characters". Files: `ime/editor/EditorInstance.kt` (`commitClipboardItem`) and `AbstractEditorInstance.kt`.
5. The keyboard's Copy and Cut buttons ask the app itself to copy (`performContextMenuAction(android.R.id.copy)`). The history then picks the text up from the system clipboard, with no size limit from the keyboard side.
6. Never add a phantom space in front of pasted text.
7. Search in clipboard history; show the size of each clip (words and lines).
8. Snippets: give a pinned clip a name and insert it from a smartbar button. (Built in 6B.)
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

- No GPL code. Apache-2.0, MIT and BSD only. (Training data may also be CC BY, with credit.)
- No internet permission without an explicit decision.
- Every change builds green on GitHub Actions before you test it on your phone.
- Changed FlorisBoard files get a "Modified by Avatartype" line.

## Risks

- **Typing quality** is where Gboard is strongest. It's the biggest risk, and it's Phase 2's job.
- **The base is an alpha.** Expect some upstream bugs; fix them as they show up.
- **We own the engine now.** FlorisBoard's future work is built on their new engine and won't merge cleanly, so fixes come over one at a time.
- **AI-written code needs real-phone testing.** Each feature gets a written test list, run on your phone before moving on.

## Next steps

1. Owner: install dev-latest (2C to 5A). Type normally for a day, then run Typing check with Avatartype and with
   Gboard and send both results, plus the Typing Lab results. This decides the gates of 1A and 3B.
2. Done: 4C (three words back) and 5A (swipe typing). 4B is dropped: there is no model to run.
3. 6A and 6B are built (open in 6B: arrow keys and closing brackets in code mode). 5B: the owner's first swipes needed no change; a check at
   chat speed is open.
   7A (Hinglish voice typing) and 7B (Hindi script) are built, waiting for the owner's phone. 7C: the open points are in `docs/release.md`.
