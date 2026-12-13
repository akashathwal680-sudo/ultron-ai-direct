# ULTRON AI

Native Android starter for a personal assistant. The app supports foreground speech recognition, Android text-to-speech, text commands regardless of Voice Mode, an in-memory AI conversation, and local Android actions: open launcher apps/Settings, read date and time, web search, save local notes, create an alarm via Clock, start a calendar reminder draft, open the dialer, and draft/share messages for the user to review. It does not continuously listen or send messages/place calls silently.

## Hands-free foreground mode

Enable **Voice Mode ON**. The app requests microphone and notification permissions, starts a foreground microphone service, and shows a persistent “ULTRON is active” notification with Stop. Say **“Ultron”** to receive “Yes Boss, kya kaam hai?”, then speak the command. A command such as “Ultron, open settings” is also accepted. The foreground service remains active while Android allows it and stops when the notification's Stop action or app switch is used.

This is a real foreground wake/listening implementation, not a simulated wake word. It uses Android's SpeechRecognizer, whose availability and network behavior vary by device and OEM. Android background microphone restrictions can suspend recognition when the app is minimized or the device enters restricted states. An always-on, fully offline wake model would require a bundled on-device wake-word model and additional runtime/model licensing work.

## Requirements

- Android Studio with Android SDK 35 and JDK 17+ (the Gradle Android plugin config is in this project).
- Android device/emulator, Android 8.0+.
- Optional backend: Node.js 20+ and an OpenAI API key.

## Build and install

Open this directory in Android Studio, install Android SDK 35, and allow Gradle sync. Run the `app` configuration on a device/emulator or use Gradle 8.9 to run `gradle testDebugUnitTest assembleDebug`. The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. The GitHub Actions workflow also builds and tests the debug APK on pushes; download `ultron-debug-apk` from the workflow run's Artifacts section.

The current build environment did not include Android SDK/Gradle or a connected device, so an APK/device test has not been produced here.

## AI backend

The app does not contain a provider API key. Start the optional backend:

```sh
cd backend
OPENAI_API_KEY='your-server-side-key' ULTRON_CLIENT_TOKEN='a-long-random-client-token' npm start
```

Set `OPENAI_MODEL` and `PORT` as needed. Configure the backend URL and matching client token in the app's Settings / Help, for example `https://your-host`. Use HTTPS for a deployed server. The backend forwards only to OpenAI and never returns its provider credential; API usage is billed to the key owner. The sample service requires a client token and limits each IP to 20 requests/minute. Add production-grade authentication, rate limiting, and abuse controls before public deployment.

For Android debug-emulator testing against a backend on the host machine, enter `http://10.0.2.2:3000`. Cleartext HTTP is enabled only in the debug manifest; release builds require HTTPS.

## Voice, privacy, and limits

Voice Mode starts OFF. Turning it ON only enables the microphone button; the app captures speech only after an explicit tap and stops after one utterance or Stop Listening. Android's configured recognition service may process speech according to its own privacy policy. Microphone permission is requested at first use. A permanently denied permission can be enabled in Android App info > Permissions.

The “Ultron” phrase is recognized only as part of a user-started, foreground speech session; there is no always-on wake-word engine. Local notes are stored in app-private preferences. AI conversation context is held in memory for the current process only.

Phone capabilities vary by device and installed apps. Calls open the dialer, messages open a reviewable draft/share target, alarms open Clock, and reminders open Calendar; the user completes any confirmation or send/save action. Restricted toggles such as Wi-Fi/mobile data/Bluetooth are not attempted. General questions require the optional configured backend; unsupported requests are not reported as completed.
