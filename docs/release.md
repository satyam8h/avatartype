# Releasing Avatartype

State on 27 December 2026: everything on the code side is ready (stage 7C). No release key exists yet and nothing is released.

## 1. Before the first release

- [ ] Owner's phone tests: voice typing, Hindi script, Typing check against Gboard, swiping at chat speed
- [ ] Voice pack at a public address, and a download button in the voice typing screen
- [ ] A contact address in `PRIVACY.md`, and its "DRAFT" mark removed
- [ ] Check that nobody else has "Avatartype" as a trademark
- [ ] Release key (below)

## 2. The release key

Whoever has this key can publish updates of the app, and **if it is lost, installed apps can never be updated again**. The owner
makes it, nobody else should see it, not even Claude. On an Android phone, with Termux (from F-Droid or its GitHub page):

    pkg install openjdk-17
    keytool -genkeypair -keystore avatartype-release.keystore -storetype PKCS12 -alias avatartype -keyalg RSA -keysize 4096 -validity 10000
    base64 -w0 avatartype-release.keystore > key.txt

`keytool` asks for a new password. Keep the keystore and the password in two safe places outside the phone. Then on GitHub in the
browser: Settings > Secrets and variables > Actions > New repository secret, three times:

| Name | Value |
| --- | --- |
| `RELEASE_KEYSTORE_BASE64` | the text in `key.txt` |
| `RELEASE_KEYSTORE_PASSWORD` | the password |
| `RELEASE_KEY_ALIAS` | `avatartype` |

Delete `key.txt` afterwards. Never put the key, the password or `key.txt` into the repository or a chat.

## 3. Making a release

1. Raise `projectVersionCode` (every release needs a higher number) and `projectVersionName` in `gradle.properties`, push to `main`.
2. GitHub > Actions > Release > Run workflow. It builds, checks permissions, app ID, key, credits and page size, and makes a
   **draft** release with an APK (for phones) and an AAB (only for Google Play).
3. Install the APK, try it, then publish the draft by hand.

The release has another app ID than the dev build, so both can be installed. To move over: Backup in the dev build,
Restore in the release. Learned words and the voice pack don't move.

## 4. Where to publish

**From GitHub (APK).** Google is extending developer verification to all countries and installation sources during 2027: apps
from developers who haven't verified themselves will need an extra step on certified phones. There is a free account type for
students and hobbyists with a limited number of devices. See https://developer.android.com/developer-verification.

**Google Play.** A one-time fee, identity check, and for new personal accounts a closed test with at least 12 testers who stay
opted in for 14 days in a row. See https://support.google.com/googleplay/android-developer/answer/14151465. Plan for 15 or more
testers. This fits the gate of stage 7A (10 people use voice typing for a week).

Answers for Play's forms, from what the app does:

- Data safety: no data collected, no data shared. The app has no internet permission.
- Microphone: voice typing, started by the user, worked out on the device.
- Privacy policy: address of `PRIVACY.md` on GitHub.
- Ads: none. Category: Tools. Age: not made for children.

Short description (80 characters at most):

> Private keyboard for Hinglish: smart clipboard, swipe and offline voice typing

Full description:

> Avatartype is a keyboard for people who write English and Hinglish, and it can't send what you type anywhere: it has no
> internet permission.
>
> • Suggestions and autocorrect that know Hinglish
> • Swipe typing
> • Hindi script: type "namaste", get नमस्ते
> • Voice typing for Hindi and Hinglish without internet (needs a separate voice pack of about 70 MB)
> • Clipboard with search, snippets and very long texts
> • Your photo as the keyboard background
>
> Based on the open-source project FlorisBoard; not affiliated with it. Swipe typing is powered by FUTO Swipe.
