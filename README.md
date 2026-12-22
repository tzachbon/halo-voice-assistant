# <img src="docs/icon.svg" width="40" height="40" align="absmiddle" alt=""> Halo

An experimental voice assistant for Android. Hold the power button and talk. Halo sees your screen and can open apps, tap, type, call and text for you.

**[Download the latest APK](https://github.com/tzachbon/halo-voice-assistant/releases/latest)** · [Website](https://tzachbon.github.io/halo-voice-assistant/) · [Changelog](CHANGELOG.md)

Halo is a modified copy of [Joyride](https://github.com/fundotinc/joyride), itself an experimental port of OpenAI's Skydive. It is not affiliated with OpenAI or fun.inc.

## Can I use it?

You need all of these:

- **ChatGPT Pro with Skydive access.** Pro accounts in the EU/EEA, Switzerland and the UK don't have it. See [OpenAI's announcement](https://openai.com/index/meet-skydive/) for the full rules.
- **Android 13 or later** on an ARM phone, 32-bit or 64-bit.
- **To be fine with an experiment.** Halo has been tried on one phone so far. It can misunderstand you or tap the wrong thing. It isn't an official Skydive client, so OpenAI can change or block its access at any time.

## What it shares

Read this before you install. During a session, Halo sends OpenAI:

- **Your microphone**, except while it is muted or Halo is speaking.
- **Your screen**, about three pictures a second, including messages and anything else on it. This continues while the microphone is muted.
- **Its memory:** your name, if you saved one, and everything you asked it to remember.
- **Your time and time zone, battery level, next alarm, and calendar** for the next 24 hours. The calendar needs your permission.

Halo uses Android's **Accessibility service** to see the screen, tap, swipe and type. With your permission it can also **place calls, send texts and read contacts**. Contacts are looked up on the phone, but a name that appears on the screen is part of the picture.

The phone's text-to-speech app reads answers aloud. If it uses an online voice, it sends the text to that voice's provider.

Memory and your ChatGPT sign-in are stored only in the app. The sign-in is encrypted. Halo has no server, ads or analytics.

## Install

1. Download `halo-<version>.apk` from the [latest release](https://github.com/tzachbon/halo-voice-assistant/releases/latest) and open it on your phone.
2. Open Halo and sign in with ChatGPT.
3. Tap **Enable app access**, then turn on **Halo Controls** in Accessibility. If Android blocks it, open App info → ⋮ → **Allow restricted settings**, then try again.
4. On **Make Halo your assistant**, tap **Open assistant settings**, choose Halo and go back. Halo starts and tells you what to say.
5. If holding the power button still opens the power menu, search Android Settings for **Press & hold power button** and choose **Digital assistant**.
6. Allow the microphone when asked. Contacts, calls, texts and calendar are optional.

### Get updates with Obtainium

[Obtainium](https://github.com/ImranR98/Obtainium) installs apps from their release pages and tells you about updates.

1. In Obtainium, tap **Add App**.
2. Paste `https://github.com/tzachbon/halo-voice-assistant` and tap **Add**.
3. Install Halo, then continue from step 2 above.

<details>
<summary>Check the download</summary>

Each release has a `.sha256` file. In the folder with both files, run `sha256sum -c halo-<version>.apk.sha256`.

Releases are signed with a certificate that has this SHA-256 fingerprint. `apksigner verify --print-certs` shows it:

```
31a8103a9191357d6c227354cc6a7b945a563d687e40f7ccbdf9f9ec764256d0
```

</details>

## Use

Hold the power button and talk. The Quick Settings tile and the widget start the same session.

| Dots around the screen | Meaning |
|---|---|
| A thin line | Connecting |
| A thin line that piles up with your voice | Listening |
| Taller | Speaking |
| Tall and fast | Doing something on the screen |
| Grey | Microphone muted |

- **Stop.** Hold the power button again, or tap the tile or the notification. A session also ends when the screen locks, and after 10 minutes.
- **Calls and texts.** Say “call Dana” or “text Dana I'm late”. Halo reads it aloud, then waits 2.5 seconds. Hold the power button to cancel. If it can't read it aloud, it doesn't run.
- **Everything else on the screen** has no such pause. That includes WhatsApp: Halo fills in the message, then presses Send on the screen.
- **Apps.** Say “open Spotify”, then ask for what you want to do there.
- **Memory.** Say “remember…” or “forget…”, or open **••• → Memory**. You can add your name there.
- **Settings.** Say “open your settings” or “make your pointer Comet”, or open **••• → Settings**. You can change the pointer, the glow and how fast Halo speaks.
- **Start over.** **••• → Reset Halo** runs setup again or erases everything.
- **Voice and language.** Halo answers in the language you speak, if the phone has a voice for it. Choose voices under **••• → Voice**.
- **Screen capture.** If Halo Controls can't take screenshots, Android's screen sharing prompt appears instead.

## Build

You need JDK 21, Android SDK 37 and Build Tools 37.0.0 or 36.0.0. Set `JAVA_HOME` and `ANDROID_HOME`, then run:

```sh
./gradlew assembleDebug
```

Install `app/build/outputs/apk/debug/app-debug.apk`. It appears as **Halo Dev**, next to a release install. See [CONTRIBUTING.md](CONTRIBUTING.md) for tests, the code layout and releases.

## Help

- Found a bug or have an idea? [Open an issue](https://github.com/tzachbon/halo-voice-assistant/issues).
- Found a security problem? Report it privately. See [SECURITY.md](SECURITY.md).

## License and credits

[MIT](LICENSE). Halo is built on Joyride by [fun.inc](https://fun.inc/) and its contributors. The assistant registration and spoken replies are adapted from [Freefall](https://github.com/colonelpanic8/freefall). The setup screens are adapted from nOS under Apache 2.0. See [NOTICE](NOTICE).
