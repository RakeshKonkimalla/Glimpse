# Glimpse

Ask a question about the Android screen you’re already looking at. Tap Glimpse’s floating camera, speak, and pause. Glimpse uses the screenshot and your question together, then displays the answer in **the language you spoke**. Android reads it aloud when a matching voice is available. There’s no language picker.

**[Watch the 19-second Android demo](https://rakeshkonkimalla.github.io/portfolio/#glimpse-demo)** · [Try the browser simulation](https://rakeshkonkimalla.github.io/Glimpse/) · [Device tests and release checklist](ANDROID-RELEASE.md)

[<img src="docs/glimpse-telugu-preview.jpg" width="220" alt="Android Clock with a Glimpse overlay answering in Telugu. Watch the captioned demo.">](https://rakeshkonkimalla.github.io/portfolio/#glimpse-demo)

### An English screen, a Telugu question

> **Question:** ఈ స్క్రీన్ మీద ఉన్న రెండు అలారాల సమయాలు ఏమిటి? *(What are the times of the two alarms on this screen?)*
> **Answer:** ఉదయం 8:30, ఉదయం 9:00. *(8:30 AM and 9:00 AM.)*

The recording uses a virtual Pixel, a prerecorded Telugu question, a real Android Clock capture, and a live Gemini answer. The spoken answer in the video is **added narration**, not captured phone audio. Telugu read-aloud was separately confirmed on a Vivo phone. The browser simulation uses sample screens and canned answers on GitHub Pages; it doesn’t run the Android app.

## Try it on Android

This is a **sideloadable test app**, not a Google Play release. Build with JDK 17 and Android SDK Platform 35. The minimum supported API level is 26 (Android 8). No provider key is needed at build time.

```sh
cd android
./gradlew assembleDebug   # APK: app/build/outputs/apk/debug/app-debug.apk
./gradlew installDebug    # With an authorized USB-debugging device connected
```

1. Open **Glimpse → Grant Permissions**. Allow the floating overlay and notifications when requested. Enable microphone access for spoken questions.
2. Tap **Launch Glimpse**, enter your own Gemini API key for this session, and approve Android’s screen-sharing prompt. Start with **a single app** and non-sensitive content.
3. Open Clock, tap the floating camera, ask a question, and pause. With no microphone permission or no speech, Glimpse describes the screen in the phone’s language instead.
4. Use **Stop** in the persistent notification to end sharing. Protected screens can hide overlays or block capture.

**No spoken answer?** Tap **Test Telugu voice** on Glimpse’s launch screen. It tests the same playback code without a key, screenshot, or network request to Gemini. If Android reports missing voice data, open **Text-to-speech** in Settings and install the matching voice. If playback finishes silently, check media volume and Bluetooth output.

## How a tap becomes an answer

- **Capture:** A Kotlin foreground service hides the overlay and uses `MediaProjection` and `ImageReader` to acquire one frame. Android 14+ allows one virtual display per consent grant: Glimpse reuses the display but detaches its surface between taps.
- **Listen:** `QuestionRecorder` captures the question into memory. It stops after a pause, four seconds without speech, or a twelve-second recording limit. It does not save microphone input to disk.
- **Answer:** `GeminiClient` sends a scaled JPEG and optional WAV clip to `gemini-3.5-flash-lite`. Gemini returns answer text and a language tag. The floating result card offers copy and dismiss; `VoiceManager` asks Android for a matching voice and reports playback failures.

**Data and cost:** Each camera tap sends that selected screen image and optional voice clip to Google Gemini using your key. The key is held in memory for the session, not compiled into the APK. Provider usage charges may apply. Avoid capturing passwords, payment details, or private conversations.

## What was tested

On an Android 15 virtual Pixel, two consecutive taps captured Clock and Contacts under one consent grant. Stopping the service removed its projection, overlay, and notification. On a physical Vivo, the test APK installed and Telugu playback was confirmed.

A useful failure: on two controlled Clock screenshots, Gemini read all four alarm schedules correctly but misread **two of four switch states**. The current request tells it not to infer a toggle from color or position alone. That is a guardrail, not an accuracy guarantee. See the [test evidence and reproducible check](ANDROID-RELEASE.md).

To run the separate web simulation locally, use Node.js 18+ and run `cd web-demo && npm start`, then open <http://localhost:3000>. No API key is needed for the sample walkthrough.
