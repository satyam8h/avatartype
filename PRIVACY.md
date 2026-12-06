# Avatartype privacy policy (DRAFT)

Last updated: 6 December 2026.
Status: draft for the dev builds. It must be checked against the actual release build and
hosted at a public address before Avatartype goes on the Play Store.

## Short version

Avatartype does not have internet access. What you type stays on your phone.

## Details

- **No internet permission.** Avatartype does not ask Android for the internet permission,
  so it cannot send anything you type over the network. (Check for every release: the
  merged manifest of the release APK must not contain `android.permission.INTERNET`.)
- **What is stored on your phone:** your settings, themes, your personal dictionary and,
  if you turn it on, your clipboard history. All of it is kept in the app's private storage.
- **Android backup:** if your phone's backup is turned on, Android may back up Avatartype's
  settings, themes and personal dictionary to your Google account. Clipboard history is not
  part of that backup. (To verify on Android 12 and newer before release.)
- **Sensitive clips:** clips that Android marks as sensitive, such as passwords copied from
  a password manager on Android 13 and newer, are hidden in the clipboard view. You can have
  them deleted automatically under Settings > Clipboard.
- **Crash reports** are never sent automatically. If the app crashes, it shows a report
  that you can copy and share yourself if you want to.

## Contact

During development: the issue tracker of this repository. A public contact address is
needed before release.
