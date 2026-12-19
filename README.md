# Dihslexic

An offline text-to-speech reader for Android. Import a webpage, a PDF or pasted text, and Dihslexic reads it aloud while it highlights the words as they are spoken.

All speech is generated on the phone. Once the voice models are downloaded, the app works with no internet connection.

## Features

- **Four tabs:** Home, Import, Library and Voices.
- **Importers:**
  - **Webpage:** paste a link, browse to the page, then tap *Extract & Listen*.
  - **PDF:** headers, footers and hyphenated line breaks are cleaned up.
  - **Paste:** paste or type any text.
- **Player:**
  - Highlights the current sentence and word.
  - Full-screen reading mode that shows only the text.
  - Playback speed control and sleep timer.
  - Seek bar that shows how much audio is ready.
- **Quick language switch:** pick English, Français, العربية or another language in the Voices tab. This replaces automatic language detection, and the app remembers which engine and voice you use for each language.
- **Library:** your documents, with reading progress and monthly listening time.

## Speech engines

| Engine | Languages | Notes |
|---|---|---|
| **Phonon 40M** | English, French, Arabic | Best quality for Arabic and French. The model must be downloaded from Hugging Face; see below. |
| **Phonon 31M** | English | Public model, no sign-in needed. |
| **Supertonic** | English and other languages | The original engine of this app. |
| **System TTS** | Any language your phone supports | Uses the text-to-speech engine installed on the phone. |
| **HTTP TTS** | Depends on the server | Sends text to a TTS server you choose. |

### Downloading the Phonon 40M models

The 40M models are gated on Hugging Face: each account has to accept the terms once before it can download them.

1. Open **Voices**, tap the sliders icon, and scroll to **Phonon models**.
2. Tap **Get access to 40M models** and sign in to Hugging Face with your email and password.
3. On each model page (Arabic, French, English), tap **Agree and access repository**.
4. Tap **Download**. Progress is shown in a notification.

> **License note:** the Phonon 40M models are licensed **CC BY-NC 4.0**, which allows non-commercial use only. Phonon 31M is Apache 2.0. The models are not included in this repository.

## Building

Requirements:
- JDK 21
- Android SDK
- Rust with the Android target, for the Supertonic native library

```bash
./gradlew assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. If the Rust library is already built, skip that step with:

```bash
./gradlew assembleDebug -x cargoBuild -x cargoBuildArm64
```

`app/src/main/jniLibs/arm64-v8a/libptts_ffi.so` is the Phonon runtime. It is a prebuilt arm64 library compiled from [gradium-ai/xn-ptts](https://github.com/gradium-ai/xn-ptts), crate `ptts-ffi`.

Run the unit tests with:

```bash
./gradlew testDebugUnitTest
```

## License and credits

Dihslexic is a modified version of [Supertonic for Android](https://github.com/DevGitPit/supertonic-android) and is released under the **GNU GPL v3**, the same license; see [LICENSE](LICENSE).

- [Supertonic](https://github.com/supertone-inc/supertonic): lightweight on-device TTS models.
- [Phonon / xn-ptts](https://github.com/gradium-ai/xn-ptts) by Gradium (MIT / Apache 2.0): Phonon runtime. Models: [gradium on Hugging Face](https://huggingface.co/gradium).
- [ONNX Runtime](https://github.com/microsoft/onnxruntime) (MIT): on-device model inference.
- [PdfBox-Android](https://github.com/TomRoush/PdfBox-Android) (Apache 2.0): PDF text extraction.
- [jsoup](https://jsoup.org/) (MIT): HTML parsing and cleanup.
- [Readability.js](https://github.com/mozilla/readability) (Apache 2.0): article extraction from webpages.
- [JNA](https://github.com/java-native-access/jna) (Apache 2.0 / LGPL 2.1): native library loading.
- [Jetpack Compose](https://developer.android.com/jetpack/compose), [Media3](https://developer.android.com/media/media3) and [Room](https://developer.android.com/training/data-storage/room) (Apache 2.0).
