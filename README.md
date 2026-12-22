# Joyride Assistant

A private, modified copy of [Joyride](https://github.com/fundotinc/joyride), an experimental port of OpenAI's Skydive to Android. It adds:

- **Default digital assistant.** Choose it under **Settings → Apps → Default apps → Digital assistant app**, then long-press power to start.
- **No screen sharing prompt.** Joyride Assistant Controls takes screenshots about three times a second. Android's prompt appears only if that fails.
- **Spoken replies.** Android text to speech reads Skydive's answers. The microphone pauses while it talks.

It requires ChatGPT Pro with Skydive access, outside the EU, Switzerland and the UK, and Android 13 or later. See the [checks](docs/assistant-checks.md).

## How to use

1. Unpack the Joyride package.
2. Sign in with ChatGPT.
3. Tap **Enable app access**, then turn on [**Joyride Assistant Controls**](docs/controls.jpg) in Android’s Accessibility settings.
4. Tap **Start**.

On Samsung Galaxy, go to **Accessibility → Installed apps → Joyride Assistant Controls** and turn on the top switch.

To launch from Quick Settings, open the **•••** menu, choose **Add to Quick Settings**, and confirm. Tap the Joyride tile to start a session. When it shows **Active**, tap it again to stop sharing.

To add a home screen widget, open the **•••** menu and choose [**Add Widget to Home**](docs/widget.png). Tap Joy in the widget to start a session. The widget stays empty until the session ends and Joy returns.

During a session, Joyride shares your screen and microphone audio with OpenAI. Return to Joyride and tap **Stop** to end sharing. Sessions end automatically after 10 minutes.

Choose **••• → Mute microphone** in Joyride while connecting or during a call. Screen sharing and remote control continue. Choose **Unmute microphone** in the same menu to speak again.

## Develop

Use JDK 21, Android SDK 37, Build Tools 37.0.0 or 36.0.0, and Node 24+. Set `JAVA_HOME` and `ANDROID_HOME`.

For a debug build, run `./gradlew assembleDebug` and install `app/build/outputs/apk/debug/app-debug.apk`.
Look for **Joyride Assistant Dev** and **Joyride Assistant Controls (Dev)** when testing alongside the release app.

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
