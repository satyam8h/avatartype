# Avatartype privacy policy (DRAFT)

Last updated: 27 December 2026.
Status: draft for the dev builds. It must be checked against the actual release build and
hosted at a public address before Avatartype goes on the Play Store.

## Short version

Avatartype does not have internet access. What you type and say stays on your phone.

## Details

- **No internet permission.** Avatartype does not ask Android for the internet permission,
  so it cannot send anything you type over the network. (Check for every release: the
  merged manifest of the release APK must not contain `android.permission.INTERNET`.)
- **What is stored on your phone:** your settings, themes, your personal dictionary and,
  your clipboard history (on by default, up to 500 clips; you can turn it off). All of it is kept in the app's private
  storage. Clips longer than 20,000 characters are kept in a file of their own there, which is deleted with the clip.
- **Learning:** Avatartype remembers new words and how often you use a word after another one, so
  that its suggestions fit you. It keeps counts, never your sentences. It doesn't learn in password
  and number fields, in fields that ask for no learning, in incognito mode or from pasted text. What it
  has learned is not part of any backup. Hold a suggestion to remove one word, or use
  Settings > Typing to switch learning off or delete everything. It also learns where your fingers usually
  land on each key, as an average.
- **List of corrections:** if you switch it on under Devtools > Typing check, Avatartype keeps the last 300 words
  that autocorrect has changed, without the text around them, until you delete them. It is off by default.
- **Microphone:** used only for voice typing, and only if you allow it. It is on from the moment you tap the mic until the bar
  stops listening, at the latest 15 seconds after your last word. Your voice is turned into text on the phone and kept in
  memory only until then. It is never saved or sent.
- **Android backup:** if your phone's backup is turned on, Android may back up Avatartype's
  settings, themes and personal dictionary to your Google account. Clipboard history,
  learned words, the voice pack and your keyboard photo are not part of it. Dev builds from before 27 December 2026 didn't
  tell Android 12 and newer correctly what to leave out.
- **Sensitive clips:** clips that Android marks as sensitive, such as passwords copied from
  a password manager on Android 13 and newer, are hidden in the clipboard view and deleted
  after 60 seconds. You can change that under Settings > Clipboard.
- **Crash reports** are never sent automatically. If the app crashes, it shows a report
  that you can copy and share yourself if you want to.

## Contact

During development: the issue tracker of this repository. A public contact address is
needed before release.
