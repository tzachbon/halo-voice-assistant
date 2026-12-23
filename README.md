# <img src="docs/icon.svg" width="40" height="40" align="absmiddle" alt=""> Halo

An experimental voice assistant for Android. Hold the power button and talk. Halo sees your screen and can open apps, tap, type, call and text for you.

**[Download the latest APK](https://github.com/tzachbon/halo-voice-assistant/releases/latest)** · [Website](https://tzachbon.github.io/halo-voice-assistant/) · [Changelog](CHANGELOG.md)

Halo is a modified copy of [Joyride](https://github.com/fundotinc/joyride), itself an experimental port of OpenAI's Skydive. It is not affiliated with OpenAI or fun.inc.

## Can I use it?

You need all of these:

- **ChatGPT Pro with Skydive access.** Pro accounts in the EU/EEA, Switzerland and the UK don't have it. See [OpenAI's announcement](https://openai.com/index/meet-skydive/) for the full rules. Only [your own server](#use-your-own-server) works without Skydive access.
- **Android 13 or later** on an ARM phone, 32-bit or 64-bit.
- **To be fine with an experiment.** Halo has been tried on one phone so far. It can misunderstand you or tap the wrong thing. It isn't an official Skydive client, so OpenAI can change or block its access at any time.

## What it shares

Read this before you install. During a session, Halo sends OpenAI:

- **Your microphone**, except while it is muted or Halo is speaking.
- **Your screen**, about three pictures a second, including messages and anything else on it. This continues while the microphone is muted.
- **Its memory:** your name, if you saved one, and everything you asked it to remember.
- **Your time and time zone, battery level, next alarm, and calendar** for the next 24 hours. The calendar needs your permission.

Halo uses Android's **Accessibility service** to see the screen, tap, swipe and type. With your permission it can also **place calls, send texts and read contacts**. Contacts are looked up on the phone, but a name that appears on the screen is part of the picture.

If you turn on [your own server](#use-your-own-server), it gets this instead of OpenAI: your words as text, a picture of your screen for each step, Halo's memory, the facts about your day, and what Halo says itself. That can include the names of contacts that match who you asked for. Android's speech recognition app turns your voice into text, and may send the sound to its provider.

If you choose [GPT-Live](#talk-over-halo-with-gpt-live), your microphone streams to OpenAI all through the session, also while Halo speaks, unless you mute it. OpenAI also gets what Halo says, including names and messages. Your server gets the rest, as above.

The phone's text-to-speech app reads answers aloud. Halo prefers an online voice when there is a good one, because it sounds more natural. That voice's provider gets the text. To keep it on the phone, choose a voice without “online” under **Settings → Voice** for each language you use, and for English, which Halo falls back to.

Memory, your ChatGPT sign-in and your server's API key are stored only in the app. The sign-in and the key are encrypted. Halo has no server, ads or analytics. It keeps a small log on the phone with times, states and error names, never what you say or see, and doesn't send it anywhere.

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

- **Close.** Say “close” or “goodbye”, or hold the power button again. On Android 16 QPR1 and later, a **Halo** chip sits in the status bar while it runs: tap it to stop or mute Halo. Where there is no chip, tap the small × at the right edge. You can turn the × on or off in **Settings**. The tile and the notification work too. A session also ends when the screen locks, and after 10 minutes.
- **Calls and texts.** Say “call Dana” or “text Dana I'm late”. A text waits for your yes on a card. Halo then reads the call or text aloud and waits 2.5 seconds. Hold the power button to cancel. If it can't read it aloud, it doesn't run.
- **Critical buttons.** Before Halo presses something like Send, Submit, Post, Pay, Book or Delete, it shows a card with the app, the button and what it holds. Tap to answer. With your own server or GPT-Live you can also answer aloud. Without an answer for 30 seconds, or if the screen changes, it doesn't press it. Halo can't tap its own card.
- **What the card can miss.** Halo finds these buttons by their name in English or Hebrew, and asks the model to point out the rest. A button with only a picture can slip through if the model doesn't notice it. Other taps, swipes and typing don't ask.
- **Apps.** Say “open Spotify”, then ask for what you want to do there.
- **Memory.** Say “remember…” or “forget…”, or open **Settings → Memory** in Halo. You can add your name there.
- **Workflows.** Lead Halo through a task, then say “save this as a workflow called Lunch”. Next time, say “do Lunch”. Until you have your first workflow, Halo offers this itself when a task looks worth keeping. It saves nothing without your yes. Change them under **Settings → Workflows**, or paste an [Agent Skill](https://agentskills.io). Whatever answers you gets the names and descriptions in every session, and the steps when they are needed (OpenAI voice gets them at the start). With OpenAI voice you can use workflows, but not save them by voice yet.
- **Settings.** Say “open your settings” or “make your pointer Comet”, or open Halo and tap **Settings**. Halo can change them for you too, except the ones only you should: sign-in, reset, phone permissions, the default assistant and your server's address and key. Those are locked during a session.
- **Start over.** **Settings → Reset Halo** runs setup again or erases everything.
- **Voice and language.** Halo answers in the language you speak, if the phone has a voice for it. Choose voices under **Settings → Voice**.
- **Screen capture.** If Halo Controls can't take screenshots, Android's screen sharing prompt appears instead. Your own server doesn't work without them.

## Use your own server

This is an early test. Halo can send requests to a server you choose instead of OpenAI voice, if the server has an OpenAI-compatible `/chat/completions` API and the model accepts pictures and tools.

1. Open Halo, then **Settings → My server**.
2. Enter the `https` address, such as `https://example.com/v1`, the model name and your own API key. Tap **Save and use**.

Halo doesn't ask for Android 17's local network permission, so a server on your home network may not connect there.

**Pictures of your screen go to that server**, so use one you trust. Requests may cost money there.

Halo reads each text and WhatsApp message back and sends it only after you say yes. It asks before calls too, except after a plain “call Dana”. You can answer aloud or on the card. The server can't change the call or text you said yes to. For WhatsApp, Halo opens the chat with that message, and the server then presses Send on the screen. Say yes in English or Hebrew.

You still sign in with ChatGPT, but your own server doesn't need Skydive access.

You still need the ChatGPT sign-in. To go back, choose **OpenAI voice** under **Settings → Model**, or say “use OpenAI”. A change counts from the next session.

## Talk over Halo with GPT-Live

GPT-Live listens and talks at the same time, so you can interrupt Halo. Your own server still looks at the screen and taps, and Halo itself still asks before a text and waits for your own yes. GPT-Live reads that question. If it changes the name or the message, only a tap on the card counts. A number it says as a word isn't checked, so look at the card when the number matters.

1. Set up [your own server](#use-your-own-server).
2. Choose **GPT-Live** under **Settings → Model**, or say “use live”. It counts from the next session.

It uses the voice allowance of your ChatGPT plan, not an API key. OpenAI has no documented way for other apps to do this, so it can stop working at any time. OpenAI doesn't list Hebrew for it.

## A better English voice

Halo can read English with a speech server of yours instead of the phone, for example [Kokoro](https://huggingface.co/hexgrad/Kokoro-82M). Any server with OpenAI's `/audio/speech` works, if it can answer with `pcm`: 24 kHz, 16-bit, mono.

1. Open Halo, then **Settings → Voice server**.
2. Enter the `https` address, such as `https://example.com/v1`, the model and the voice, such as `af_heart`. Tap **Save and use**.

**The English text Halo reads goes to that server**, including names and messages. Other languages stay with the phone's voice, and so does English when the server can't be reached. Switch back under **Settings → English is read by**, or say “use the phone's voice”.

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
