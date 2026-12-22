# Halo

A private voice assistant for Android. It is a modified copy of [Joyride](https://github.com/fundotinc/joyride), an experimental port of OpenAI's Skydive, and it needs ChatGPT Pro with Skydive access, outside the EU, Switzerland and the UK, and Android 13 or later. See the [checks](docs/assistant-checks.md).

## Set up

1. Install Halo and sign in with ChatGPT.
2. Tap **Enable app access**, then turn on **Halo Controls** in Accessibility. If Android blocks it, open App info → ⋮ → **Allow restricted settings**.
3. Tap **Start** once and allow the microphone, contacts, calls, texts and calendar.
4. On **Make Halo your assistant**, tap **Open assistant settings** and choose Halo. The step is also in the **•••** menu until Halo is chosen.
5. Under **Settings → System → Gestures → Press & hold power button**, choose **Digital assistant**.

## Use

Hold the power button and talk. The Quick Settings tile and the widget start the same session. To end it, hold the power button again, or tap the tile or the notification. Sessions end after 10 minutes.

| Glow around the screen | Meaning |
|---|---|
| Medium | Connecting |
| Soft, grows with your voice | Listening |
| Bright | Speaking |
| Bright and fast | Doing something on the screen |
| Grey | Microphone muted |

- **Voice and language.** Halo answers in the language you speak, if the phone has a voice for it. Choose voices under **••• → Voice**.
- **Phone actions.** “Open Spotify”, “call Dana” and “text Dana I'm late” skip the screen. Halo reads a call or text aloud before it runs. Hold the power button to cancel it. WhatsApp messages are filled in for you, then sent on the screen.
- **Memory.** Say “remember…” or “forget…”, or open **••• → Memory**. Your name is there too.
- **Privacy.** During a session Halo shares your microphone, your screen, its memory, and your time, battery, next alarm and calendar for the next 24 hours with OpenAI. Memory is stored only in the app.
- **Screen capture.** Halo Controls takes about three screenshots a second. Android's sharing prompt appears only if that fails.

## Develop

Use JDK 21, Android SDK 37, Build Tools 37.0.0 or 36.0.0, and Node 24+. Set `JAVA_HOME` and `ANDROID_HOME`.

For a debug build, run `./gradlew assembleDebug` and install `app/build/outputs/apk/debug/app-debug.apk`.
Look for **Halo Dev** and **Halo Controls (Dev)** when testing alongside the release app.

```sh
./gradlew testDebugUnitTest lintRelease
node --test tests/*.test.mjs
./gradlew connectedDebugAndroidTest  # Set ANDROID_SERIAL first
```

The [device benchmark](docs/benchmark.md) runs locally without a ChatGPT account.

## Release

Bump `versionCode` and `versionName` in `app/build.gradle.kts`, then run:

```sh
SKYDROID_KEY_DIR=~/.local/share/joyride-assistant ./scripts/release.sh
```

It tests, signs and verifies. Attach `joyride.apk` and `joyride.apk.sha256` from `app/build/outputs/apk/release/` to a private GitHub Release. Keep a backup of the key: without it, updates cannot install over the current app.

---

[MIT License](LICENSE). Based on Joyride by [fun.inc](https://fun.inc/). See [NOTICE](NOTICE). Not affiliated with OpenAI or fun.inc.
