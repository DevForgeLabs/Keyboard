# GhostType Android Keyboard

This Android app packages the web keyboard in [`ghosttype-web-keyboard.zip`](ghosttype-web-keyboard.zip) as a real Android **InputMethodService**. The archive is kept at the repository root, and its original HTML, CSS, JavaScript, and README are extracted unchanged under `app/src/main/assets/webkeyboard/`. The IME uses that keyboard UI with a small Android bridge so key presses, deletion, autocorrection, suggestions, and Enter go to the focused text field in other apps.

## Install and enable

1. Install the Debug APK from the latest GitHub Actions artifact.
2. Open GhostType and tap **Enable GhostType keyboard**.
3. Enable GhostType in Android's input-method settings.
4. Tap **Select GhostType keyboard** and choose it.
5. Tap the test field in GhostType or any app to type with the keyboard.

## Download APKs

Every push and manual workflow run builds Debug and Release APKs. Open **Actions**, select the latest **GhostType Web Keyboard APK** workflow, and download the `GhostType-Web-Keyboard-<run number>` artifact. The Debug APK is easiest to install for testing.

The workflow verifies the archive, checks that extracted files match the ZIP, builds both variants, and confirms the APK registers the IME and contains its web assets.

## Build locally

With JDK 17, Gradle 8.11.1, and Android SDK 35 installed:

```bash
gradle :app:assembleDebug :app:assembleRelease
```
