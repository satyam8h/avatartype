# Avatartype

An Android keyboard built to feel as smooth as Gboard, and to beat Gboard and SwiftKey at
clipboard, code typing and privacy. Private project, early development (0.1.0-dev).

The plan and current to-do list are in [docs/PLAN.md](docs/PLAN.md).

## Install the newest dev build on your phone

1. Open this repo on GitHub (signed in) → **Releases** → **dev-latest**.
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
(`com.avatartype.keyboard`) need a separate release key, which is not set up yet. The committed
`app/avatartype-dev.keystore` is for dev builds only.

## Based on FlorisBoard

Avatartype started from [FlorisBoard](https://github.com/florisboard/florisboard)
v0.6.0-alpha02 (commit `0ea0481c`), © The FlorisBoard Contributors, licensed under the
Apache License 2.0. Avatartype is not affiliated with or endorsed by the FlorisBoard project.
See [NOTICE](NOTICE) and [LICENSE](LICENSE).

## License

- Code that comes from FlorisBoard stays under the Apache License 2.0 ([LICENSE](LICENSE)).
  FlorisBoard files that Avatartype has changed carry a "Modified by Avatartype" notice.
- Avatartype's own additions: © 2026 The Avatartype authors. All rights reserved.
