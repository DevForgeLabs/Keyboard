# GhostType Android Keyboard

The app now follows the usage described in [`ghosttype-web-keyboard.zip`](ghosttype-web-keyboard.zip): launching GhostType opens its complete web keyboard screen with the editor, toolbar, suggestions, multi-layer keys, emoji drawer, and sound control. The ZIP is preserved at the repository root, and its original HTML, CSS, JavaScript, and README are extracted unchanged into `app/src/main/assets/webkeyboard/`. The Android WebView only provides the local app shell and native clipboard support for the existing Copy button.

The APK also registers GhostType as an Android input method. That compact keyboard-only surface forwards key presses, backspace, autocorrection, suggestions, and Enter to the focused field in other apps. Enable and select GhostType from Android's input-method settings if you want to use it outside the standalone app.

## Download APKs

Every push and manual workflow run builds Debug and Release APKs. Open **Actions**, select the latest **GhostType Web Keyboard APK** workflow, and download the `GhostType-Web-Keyboard-<run number>` artifact. The Debug APK is easiest to install for testing.

The workflow verifies the archive and extracted files, builds both variants, and confirms that the launcher app, Android IME service, and web assets are packaged.

## Build locally

With JDK 17, Gradle 8.11.1, and Android SDK 35 installed:

```bash
gradle :app:assembleDebug :app:assembleRelease
```
