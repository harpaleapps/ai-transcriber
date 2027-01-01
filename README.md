# AI Transcriber

An Android app that turns speech into text on the phone itself, in English, Hindi, Marathi and Gujarati.

- **Live**: text appears as you speak.
- **Recordings**: record in the app or import an audio or video file, and get a transcript with times.
- **Corrections**: edit a transcript, and the words you correct join a personal dictionary that the app listens for from
  then on. Words can also be added by hand. The speech models themselves do not change.
- **Export**: save or share a transcript as a PDF or a text file.

The app has no internet permission: audio and text stay on the phone. Recording and transcribing go on with the screen
off. Recordings can be hours long: audio is streamed, text is saved as it is recognized, and an interrupted
transcription goes on where it stopped.

Speech recognition is [tinyasr](https://github.com/dkaraush/tinyasr) (Apache-2.0).

## Building

You need:

- Android Studio, with **NDK 28.2.13676358** (SDK Manager > SDK Tools > Show Package Details)
- Rust from [rustup.rs](https://rustup.rs), with the Android targets:

  ```bash
  rustup target add aarch64-linux-android x86_64-linux-android
  ```

Open the folder in Android Studio and run it, or, with JDK 17 or newer as `JAVA_HOME`:

```bash
./gradlew :app:installDebug
```

Gradle compiles the Rust engine along with the app. The app runs on 64-bit phones with Android 8 or newer.

## Tests

```bash
./gradlew :app:testDebugUnitTest          # audio conversion, transcript files
./gradlew :app:connectedDebugAndroidTest  # the real models on a device or emulator
cd native && cargo test                   # the bridge to the engine
```

`connectedDebugAndroidTest` uninstalls the app when it is done, and its recordings with it: use an emulator.

`native/examples/transcribe.rs` runs the engine on a computer, without Android.

## Layout

| Path | What it is |
| --- | --- |
| `app/src/main/java/.../engine` | Speech engine: one thread, one model loaded at a time |
| `app/src/main/java/.../audio` | Microphone, file decoding, conversion to 16 kHz |
| `app/src/main/java/.../data` | Recordings, transcripts and dictionary on disk, export |
| `app/src/main/java/.../work` | Live text, recorder, transcription queue, background service |
| `app/src/main/java/.../ui` | Screens |
| `app/src/main/assets/models` | tinyasr's models, unpacked |
| `native` | Rust bridge (JNI) between the app and tinyasr |
| `third_party/tinyasr` | tinyasr's source, unmodified (see `VENDORED.md`) |

To add a language, put its model file from tinyasr into `assets/models` (gunzip it first) and add a line to
`engine/Language.kt`. Each model adds 38 to 43 MB to the app.
