# Voice typing (stage 7A)

Speak Hindi or Hinglish, get it typed as chat Hinglish ("mujhe lagta hai ki ..."), or in Hindi letters while Hindi script is
on. Everything happens on the phone: the app has no internet access, and sound is only kept in memory until its phrase is typed.

## Parts

| Part | Where | What it does |
| --- | --- | --- |
| Voice pack | not in the app, `avatartype-voice-hindi.gguf`, 69 MB | the speech model, 4 bits per weight |
| Engine | `libnative/voice`, on ggml (MIT, copy in `ggml/`) | sound to Hindi letters; 1.3 MB per processor type |
| `VoiceEngine`, `VoiceSession` | `lib/native/src/main/java/com/avatartype/voice` | Java glue; cuts speech into phrases at pauses |
| `HindiToLatin` | `lib/native/.../latinime` | Hindi letters to the usual Hinglish or English spelling, with `hindi_latin.tsv` |
| `VoiceTyping`, `VoicePack`, `VoiceRow` | `app/.../ime/voice` | microphone, the pack's file, the bar |
| `VoiceScreen` | `app/.../settings/voice` | setup in three steps, speed measurement |

## Model

AI4Bharat's IndicConformer (Hindi, 120 million weights, CTC part, MIT licence), from the ONNX export
`trysem/indicconformer-120m-onnx` (revision `2ac405dd8149db2f0fe3ee5354163e85a15f09af`, CC BY 4.0). Rebuild the pack:

    python3 tools/voice/convert.py hi/model.onnx hi/vocab.json avatartype-voice-hindi.gguf

Compared on 150 short clips of spontaneous speech (Monsoon hi-IN, CC BY 4.0), share of wrong words: IndicConformer 12.1%
(198 MB) and 12.6% (this pack), Whisper models tuned for Hinglish 27 to 38% and many times slower. onnxruntime was turned down: its
Android library brings the internet permission and telemetry.

## Results

- 150 clips that no decision was based on: **12.2% of the words wrong**, 17% of the clips without any mistake.
- Hinglish spelling, 6,799 words of speakers it wasn't tuned on: 86.2% are written the way a transcriber wrote them.
- Known weakness: whole English sentences, fast talk full of English terms (half of the words wrong in recorded computer
  lessons), rare English words, names. English words come out of the model in Hindi letters and are turned back by sound.
- The time it needs is measured in the settings ("Measure the speed"). `VoiceSession` cuts phrases earlier on slow phones.

## Tests

`tools/voice/run.sh` checks the rules (also in CI); with a pack and recordings it plays them as if spoken live, also as on a
six times slower device. For the emulator test `tools/smoke-test/get-voice.sh` makes the pack from the public model
and takes one clip of FLEURS (Google, CC BY 4.0); dev builds read `no_backup/voice/test.raw` instead of the microphone if it exists.
`hindi_latin.tsv` is built by `tools/voice/romans.py DATA` from the data of `tools/hindi/count.sh` and the hand-written
`tools/voice/spellings.tsv`. Don't add words that the exam missed one by one.
