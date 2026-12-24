# Glimpse: first Android beta

**Status:** development build, not a Play release. The web demo is not evidence of Android device testing. Do not distribute a debug APK containing a provider key.

## What the Android 15 virtual Pixel test established

| Test | Observed result |
|---|---|
| Native capture, mocked analysis | Clock and an empty Contacts screen produced distinct 1080 × 2400 frames in one sharing session. The second frame showed Contacts, not the previous Clock screen. |
| Stop sharing | Tapping **Stop** in the Glimpse notification removed the overlay and notification. Android reported no active projection or Glimpse service. |
| Native capture, live analysis | `gemini-3.5-flash-lite` returned an answer in the Glimpse overlay. It correctly read **8:30 AM on weekdays** and **9:00 AM on weekends**, but said both alarms were on. Android reported `checked=false` for both switches: **2/2 schedules correct, 0/2 switch states correct** on this one screen. |

The narrated demo used prerecorded Telugu audio in an otherwise native capture and live analysis flow. The production path records a question after each tap; it does not inject demo audio. A tester confirmed Telugu playback on a Vivo via the updated app. This is not a verification of every phone, language, or voice engine. No Play beta has been published.

### Paired switch-state check (live provider replay, not a second native UI test)

Two synthetic Clock screenshots were sent in separate requests to `gemini-3.5-flash-lite`, using the updated English spoken-question prompt, 1280px JPEGs, and temperature 0.4. Only the 8:30 AM switch changed; no state labels, filenames, or Android metadata were sent. Question: “For each alarm, what time and days is it scheduled for, and is its switch on or off? If you cannot tell, say so.”

| Ground truth (8:30 / 9:00) | Model answer (8:30 / 9:00) | Schedules |
|---|---|---|
| Off / off | On / on | Both correct |
| On / off | On / off | Both correct |

Across the two frames: **2 correct, 0 abstentions, 2 incorrect** switch readings; **4/4 correct schedules**. The model missed the actual switch change and changed its answer for the switch that stayed off. This small test establishes a failure mode, not a population accuracy estimate.

To repeat:

1. In Clock, use the same two sample alarms. Use `scripts/capture-alarm-pair.py` to capture both alarms **off** for A, then only the first **on** for B. Keep the schedules, screen layout, model and request identical. Ask for each alarm’s time, days and enabled state; permit an explicit “can’t tell.”
2. For each capture, record the exact question and answer, and independently read each switch’s `checked` value from Android’s UI hierarchy. Match each switch to its alarm row. Do **not** send that ground truth to the model.
3. Score each of the four switch observations separately: **correct** = explicit state agrees with Android; **abstain** = missing or uncertain state; **incorrect** = explicit state contradicts Android. Report all three counts out of four. Score schedules separately: give credit for a row only when both its time and days are right. A correct schedule does not cancel an incorrect switch claim.

### Physical-phone voice check (Telugu playback confirmed; wider coverage pending)

On a phone with microphone permission and the relevant TTS voices installed, use a non-sensitive sample screen. In English, Telugu, Hindi and Tamil, ask the same factual question about it. For each language, record three separate results: did the recognized question preserve the speaker’s meaning, did the displayed answer match the screen in that language, and did the phone speak that answer intelligibly? Also test silence and microphone denial; record the fallback or error rather than counting it as a voice success.

## Get one real-device build working

1. Open `android/` in Android Studio. Use JDK 17 and install Android SDK Platform 35, the required build tools and platform tools in SDK Manager. Let Studio write `sdk.dir` to the ignored `android/local.properties`.
2. No API key is needed to build. For live analysis, enter your own Gemini API key in the app at launch. The key is held in memory, not stored or bundled. A local mock build skips this prompt.
3. Connect an Android phone with USB debugging, unlock it, and approve the workstation. From `android/` run `./gradlew assembleDebug`, then `./gradlew installDebug`. Open Glimpse from the launcher.
4. On a phone using only non-sensitive sample content, test: decline projection (no capture), allow projection, tap the camera twice in the same session on two different screens, ask a question, check the spoken answer, stop sharing from Android, then start a new session. Confirm the overlay and notification disappear on Stop. Test offline, missing key, missing speech provider and API quota exhaustion; results must not be presented as successful analysis.
5. Repeat on the oldest supported API and a current Android version. Verify the four advertised languages on devices with the corresponding speech engines. Record a short, consented demo from the actual Android build, not the browser mock.

## Before Play distribution

- Provide a production inference path without an embedded developer API key, e.g. an authenticated backend with request limits, provider timeouts and a spending cap. Release builds intentionally have no provider key. Validate the signed release build end to end.
- Confirm current [target API requirements](https://support.google.com/googleplay/android-developer/answer/11926878) and package availability in Play Console **before the first upload**. Keep the upload key, passwords and backups outside Git.
- Publish an accurate privacy policy, complete Data safety and permissions declarations, review foreground-service requirements, and document what goes to the speech provider and to Gemini. Review [AI-generated content requirements](https://support.google.com/googleplay/android-developer/answer/13985936), including in-app reporting where applicable.
- Create the app in the owner's verified Play Console account. Prepare the listing and actual device screenshots, enable Play App Signing, and generate a **signed Android App Bundle** using Studio. Upload to **Internal testing** first; install from Play and repeat the smoke test. Follow any [closed-test requirements for the account](https://support.google.com/googleplay/android-developer/answer/14151465) before requesting production access.
- Link the public Play listing from the portfolio only once it is actually available.

### Android 15 emulator capture check (no Gemini account)

Use a disposable virtual device with synthetic screens only. From `android/`, run `./gradlew -PmockAnalysis=true installDebug`. This explicit debug option replaces Gemini analysis with a local test response and overwrites one frame in private app cache. Normal builds do not use this mode.

1. Launch Glimpse and grant the requested permissions. In the Android projection prompt, choose the entire screen for this cross-app test.
2. Open Clock on the disposable Pixel and tap the floating camera. Android can hide overlays on Settings and other protected screens; do not bypass that behavior. When the offline response appears, run `adb exec-out run-as com.glimpse.app cat cache/debug-capture.png > /tmp/glimpse-clock.png`.
3. Dismiss the overlay, switch to the empty Contacts app, and capture again without reopening Glimpse. Save the same cache file to a different local filename and inspect both images: the second must show the second app, not the first.
4. Stop sharing; confirm that the floating button and service notification disappear. Delete the disposable AVD or uninstall the debug app to remove its cached test frame. Do not publish captured frames containing personal information.
