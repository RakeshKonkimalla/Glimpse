# Glimpse — Floating AI Screen & Voice Assistant

**Glimpse** is an Android floating screen-capture and multilingual AI voice assistant built with Kotlin, Android's `WindowManager` overlay, `MediaProjection` API, and Gemini Vision AI — paired with a zero-dependency **Local Web Demo** so anyone can test the full workflow right on desktop.

## Live Demo

🚀 **Try the Live Deployed Web Demo:** [https://rakeshkonkimalla.github.io/Glimpse/](https://rakeshkonkimalla.github.io/Glimpse/)

![Glimpse Interactive Demo](docs/glimpse-demo.gif)

> 🎬 **Full-resolution MP4 video:** [`docs/glimpse-demo.mp4`](docs/glimpse-demo.mp4)

The demo above walks through Glimpse capturing screens via the floating `📷` button and answering in **English**, **Telugu (తెలుగు)**, **Hindi (हिन्दी)**, and **Tamil (தமிழ்)** across real-world flows (UPI Payment confirmation, IRCTC Vande Bharat train ticket, and Android Accessibility Settings).

---

## How It Works

```text
Tap Floating 📷 Button (WindowManager TYPE_APPLICATION_OVERLAY)
   │
   ▼
1. CAPTURING   — Hide floating button & capture screen via MediaProjection + ImageReader -> Bitmap
   │
   ▼
2. LISTENING   — Open microphone for 3s (English / Telugu / Hindi / Tamil); silence = auto-describe
   │
   ▼
3. ANALYSING   — Send JPEG-encoded Bitmap + voice prompt to Gemini Vision (gemini-2.0-flash)
   │
   ▼
4. SPEAKING    — Display floating ResultOverlayView card (copy/dismiss) + read aloud via TTS 🔊
   │
   ▼
5. IDLE        — Ready for the next capture anywhere on the phone
```

---

## Key Features

### Android Application (`android/`)
- **Draggable Floating Capture Button (`WindowManager`)**: Uses `SYSTEM_ALERT_WINDOW` and `TYPE_APPLICATION_OVERLAY` to float over any app. Distinguishes drag gestures from tap gestures.
- **Android 14 & 15 Compliant Foreground Service**: Declares `FOREGROUND_SERVICE_MEDIA_PROJECTION` and `android:foregroundServiceType="mediaProjection"` in `AndroidManifest.xml`, invokes `ServiceCompat.startForeground(...)` with `FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION`, handles `POST_NOTIFICATIONS` on Android 13+, and cleanly processes the notification **Stop** action (`ACTION_STOP`).
- **Event-Driven Screen Capture (`MediaProjection` + `ImageReader`)**: Uses `ImageReader.OnImageAvailableListener` with a timeout guard, `WindowMetrics` on API 30+, and proper `Bitmap` recycling.
- **Pluggable AI Callback (`ScreenCaptureCallback`)**: Decouples screenshot capture (`Bitmap`) from the AI upload pipeline so you can plug in Gemini, OpenAI, or any custom vision backend.
- **Multilingual Voice + TTS (`VoiceManager`)**: Speech-to-Text (`te-IN`, `hi-IN`, `ta-IN`, `en-US`) with a 3-second countdown and automatic Text-to-Speech read-aloud in the user's language.
- **Secure Gemini Vision Client (`GeminiClient`)**: Calls `gemini-2.0-flash` using the `x-goog-api-key` HTTP header (instead of exposing keys in URL query strings) and scales bitmaps to 1280px JPEG for fast uploads.
- **Floating Result Card (`ResultOverlayView`)**: Scrollable overlay with one-tap copy-to-clipboard and dismiss.

### Interactive Local Web Demo (`web-demo/`)
- **Zero external npm dependencies** (pure Node.js 18+ HTTP server + Vanilla HTML/CSS/JS).
- **Simulated Android Phone Mode**: Preloaded realistic screens (UPI Payment, IRCTC Train Ticket, Android Accessibility Settings) rendered to a real Canvas JPEG `Bitmap` on capture.
- **Live Screen Capture Mode**: Uses the browser's `navigator.mediaDevices.getDisplayMedia()` API (mirroring Android's `MediaProjection`) to capture any real desktop window or browser tab.
- **Draggable Floating `📷` Button & Live State Machine**: Visualizes `IDLE → CAPTURING → LISTENING → ANALYSING → SPEAKING → IDLE` in real time.
- **Browser Voice Input + TTS**: Optional 3-second Web Speech API microphone input + `speechSynthesis` read-aloud in English, Telugu, Hindi, and Tamil.
- **Offline Demo Mode + Live Gemini Mode**: Works out of the box with no API key, or switches automatically to live Gemini Vision when `GEMINI_API_KEY` is provided.

---

## Project Structure

```text
Glimpse/
├── README.md
├── .gitignore
├── docs/
│   ├── glimpse-demo.gif               # Auto-playing README demo
│   ├── glimpse-demo.mp4               # Full-resolution H.264 demo video
│   └── glimpse-preview.png            # Static UI preview screenshot
├── android/
│   ├── build.gradle
│   ├── settings.gradle
│   ├── gradle.properties
│   ├── local.properties.template
│   └── app/
│       ├── build.gradle
│       ├── proguard-rules.pro
│       └── src/main/
│           ├── AndroidManifest.xml
│           ├── java/com/glimpse/app/
│           │   ├── api/GeminiClient.kt
│           │   ├── capture/ScreenCaptureCallback.kt
│           │   ├── service/FloatingWindowService.kt
│           │   ├── ui/MainActivity.kt
│           │   ├── ui/PermissionActivity.kt
│           │   ├── ui/ResultOverlayView.kt
│           │   └── voice/VoiceManager.kt
│           └── res/
│               ├── drawable/          # ic_camera, ic_close, ic_copy
│               ├── layout/            # activity_main, floating_button, view_result_overlay
│               ├── mipmap-anydpi-v26/ # adaptive launcher icons
│               └── values/            # colors, strings, themes
└── web-demo/
    ├── package.json
    ├── .env.example
    ├── server.mjs                     # Secure Node.js server + Gemini API proxy
    └── public/
        ├── index.html
        ├── styles.css
        └── app.js
```

---

## Quick Start

### 1. Run the Local Interactive Demo (macOS / Linux / Windows)

Requires **Node.js 18+**.

```bash
cd web-demo
npm start
```

Open **[http://localhost:3000](http://localhost:3000)** in your browser.

To enable **Live Gemini Vision AI** on real screenshots (instead of Offline Demo Mode):

```bash
GEMINI_API_KEY="your-gemini-api-key" npm start
```

### 2. Build & Run the Android App

1. Open the `android/` directory in **Android Studio** (Iguana / Ladybug or newer, JDK 17).
2. Copy `android/local.properties.template` to `android/local.properties` and set:
   ```properties
   GEMINI_API_KEY=AIza...
   sdk.dir=/path/to/your/Android/sdk
   ```
3. Run on an Android 8.0–15 device or emulator (`minSdk 26`, `targetSdk 35`).
4. In the app:
   - Tap **Grant Permissions** (Overlay → Microphone → Notifications).
   - Tap **Launch Glimpse** and approve the system screen-capture prompt.
   - Drag the floating `📷` button over any app and tap it to ask Glimpse about your screen.

---

## Permissions Summary (Android)

| Permission | Purpose |
|---|---|
| `SYSTEM_ALERT_WINDOW` | Draw the floating `📷` capture button and `ResultOverlayView` card over other apps |
| `FOREGROUND_SERVICE` & `FOREGROUND_SERVICE_MEDIA_PROJECTION` | Keep screen capture running reliably on Android 14 & 15 |
| `POST_NOTIFICATIONS` | Display the persistent foreground service notification with a quick **Stop** button (Android 13+) |
| `RECORD_AUDIO` | Capture 3-second multilingual voice questions |
| `INTERNET` | Send scaled screenshot + prompt to Gemini Vision API |
