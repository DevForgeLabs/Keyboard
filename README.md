# GhostType Android Keyboard

GhostType is an Android input method backed by a locally bundled WebView keyboard. The launcher and the real system keyboard use the same expanded UI in `app/src/main/assets/ghosttype/`; the original web keyboard ZIP and its extracted source remain preserved in the repository as requested.

## Features

- Dark letter and multi-layer symbol layouts, emoji drawer, suggestions, autocorrection, capitalization, and double-space punctuation.
- A lower cursor pad with word/character movement, delete-word control, and the custom 愛 symbol.
- Emoji sizing and floating drawer, one-handed layout, keyboard brightness, click sounds, and mousepad sensitivity controls.
- Offline English, हिन्दी, and Hinglish dictionary/phrase helper. Unrecognized words are preserved as typed; there is no network translation fallback.
- Optional Android on-device speech recognition. It requires microphone permission and a supported device/on-device speech model; GhostType does not fall back to remote recognition.
- Session-only learned words and no local persistence of typed text or preferences.

The standalone screen is useful for trying the layout and translation. To type in other apps, tap **Use keyboard** in GhostType and enable the input method in Android settings; then select GhostType from the keyboard picker. You can open the settings modal's microphone control to grant permission before trying voice input. On supported Android 12+ devices with an installed offline recognition model, voice uses Android's on-device recognizer.

The original `ghosttype-web-keyboard.zip` and extracted `app/src/main/assets/webkeyboard/` are retained. The older `ime/` asset folder is also retained for compatibility with the repository's asset-integrity checks; the system input method now loads the expanded `ghosttype/` UI.

## Download APKs

Every push and manual workflow run builds Debug and Release APKs. Open **Actions**, select the latest **GhostType Web Keyboard APK** workflow, and download the `GhostType-Web-Keyboard-<run number>` artifact. The Debug APK is easiest to install for testing.

The workflow checks the preserved ZIP and extracted files, builds both variants, and confirms that the launcher app, Android IME service, and keyboard assets are packaged.

## Build locally

With JDK 17, Gradle 8.11.1, and Android SDK 35 installed:

```bash
gradle :app:assembleDebug :app:assembleRelease
```
