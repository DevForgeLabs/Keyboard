# GhostType Web Keyboard for Android

This project packages the web keyboard from [`ghosttype-web-keyboard.zip`](ghosttype-web-keyboard.zip) as an installable Android application. The ZIP is preserved at the repository root, and its four files are extracted unchanged into `app/src/main/assets/webkeyboard/` and opened locally by the Android WebView. The keyboard works offline; its custom key rows, suggestions, autocorrect, emoji drawer, click sound, copy, clear, and word-learning controls are implemented by the included web app.

## Get the APK

Every push and manual workflow run builds Debug and Release APKs. In GitHub, open **Actions**, select the latest **GhostType Web Keyboard APK** run, and download the `GhostType-Web-Keyboard-<run number>` artifact. The Debug APK is the simplest build to install for testing.

The workflow checks that the ZIP is valid, verifies the extracted files exactly match the archive, builds both APK variants, and confirms that the web assets and Android launcher activity are packaged.

## Build locally

With JDK 17, Gradle 8.11.1, and Android SDK 35 installed:

```bash
gradle :app:assembleDebug :app:assembleRelease
```
