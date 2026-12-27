# Avatartype

An Android keyboard built to feel as smooth as Gboard, and to beat Gboard and SwiftKey at
clipboard, code typing and privacy. Personal project, early development (0.1.0-dev). Not ready for
other people yet, and no contributions are taken for now.

The plan and current to-do list are in [docs/PLAN.md](docs/PLAN.md).

## Install the newest dev build on your phone

1. Open this repo on GitHub → **Releases** → **dev-latest**.
2. Download `Avatartype-dev-xxxxxxx.apk` and open it. Allow installs from your browser if Android asks.
3. Open **Avatartype Dev** and follow the setup to enable and select the keyboard.

To update, install the newer APK over the old one. Settings and clipboard history are kept,
because every dev build is signed with the same dev key.

## How builds work

Every push to `main` runs [`.github/workflows/android.yml`](.github/workflows/android.yml) on
GitHub Actions. It builds an optimised APK and replaces the files in the **dev-latest** release.
Pushes to `stage/**` branches also test the APK on an emulator, and publish nothing.
No local Android setup is needed.

The dev APK uses the app ID `com.avatartype.keyboard.debug`. Release builds
(`com.avatartype.keyboard`) need a separate release key, see [docs/release.md](docs/release.md). The committed
`app/avatartype-dev.keystore` is for dev builds only. Because it is public, install dev builds only from this
repo's own releases: anyone could sign an APK with it.

## Swipe model: derived from FUTO Swipe

**The swipe model in `app/src/main/assets/ime/swipe/encoder.bin` is derived from the FUTO Swipe model and was modified**
(its weights were rounded to 16 bits and written in another file format by `tools/swipe/convert.py`). It is subject to
the FUTO Model Weights License 1.0, in
[`app/src/main/assets/ime/swipe/LICENSE-FUTO-Swipe.md`](app/src/main/assets/ime/swipe/LICENSE-FUTO-Swipe.md). Swipe
typing in Avatartype is powered by "FUTO Swipe" technology; Avatartype is not made or endorsed by FUTO. The code that
runs the model is Avatartype's own. Other credits are in [NOTICE](NOTICE).

## Based on FlorisBoard

Avatartype started from [FlorisBoard](https://github.com/florisboard/florisboard)
v0.6.0-alpha02 (commit `0ea0481c`), © The FlorisBoard Contributors, licensed under the
Apache License 2.0. Avatartype is not affiliated with or endorsed by the FlorisBoard project.
See [NOTICE](NOTICE) and [LICENSE](LICENSE).

## License

- Code that comes from FlorisBoard stays under the Apache License 2.0 ([LICENSE](LICENSE)).
  FlorisBoard files that Avatartype has changed carry a "Modified by Avatartype" notice.
- Avatartype's own additions: © 2026 The Avatartype authors. All rights reserved.
