# <img src="docs/icon.svg" width="40" height="40" align="absmiddle" alt=""> Halo

An experimental voice assistant for Android. Hold the power button and talk. Halo sees your screen and can open apps, tap, type, call and text for you.

**[Download the latest APK](https://github.com/tzachbon/halo-voice-assistant/releases/latest)** · [Website](https://tzachbon.github.io/halo-voice-assistant/) · [Changelog](CHANGELOG.md)

Halo is a modified copy of [Joyride](https://github.com/fundotinc/joyride), itself an experimental port of OpenAI's Skydive. It is not affiliated with OpenAI or fun.inc.

## Can I use it?

You need all of these:

- **A ChatGPT plan or your own server.** You choose who sees the screen and does the work, who listens and talks, and who answers your questions: **ChatGPT** or **self-hosted**. See [Providers](#providers). Halo has only been tried with ChatGPT Pro. Without ChatGPT you need no sign-in.
- **Android 13 or later** on an ARM phone, 32-bit or 64-bit.
- **To be fine with an experiment.** Halo has been tried on one phone so far. It can misunderstand you or tap the wrong thing. OpenAI doesn't document the ways Halo uses a ChatGPT plan, so it can change or block them at any time.

## What it shares

Read this before you install. What goes where depends on your [providers](#providers). Your voice, screen, memory and day go out only during a session.

| | Gets |
|---|---|
| **Vision and intelligence** | What you ask for as text (ChatGPT's voice can answer small talk itself), a picture of your screen for each step, with messages and anything else on it, the exact text and link addresses of a page when a task needs them, Halo's memory, your workflows, the facts about your day, what was said in the session, and what Halo says itself, such as matching contact names |
| **Conversation** | Your questions as text, what you and Halo said in the session, which can mention contacts and what is on your screen, Halo's memory and the facts about your day, but no picture. When you ask about an earlier talk, also the parts of up to three kept talks that fit. Only ChatGPT can search the web for an answer. It writes the search words from your question and what else it got, and OpenAI can pass them on to other search services, with roughly where you are |
| **Voice: ChatGPT** | Your microphone all through the session, also while Halo speaks, unless you mute it, and everything Halo says, including names, messages and answers about your screen. A small ChatGPT model also gets each sentence of yours as text, with the request that Halo works on or does next and the two lines said before it, to tell whether it is work for Halo |
| **Voice: self-hosted** | Your phone's speech recognition app turns your voice into text and may send the sound to its provider. Your voice server gets the English text Halo reads. The phone's text-to-speech app gets the rest |

- **Halo's memory** is your name, if you saved one, and everything you asked it to remember.
- **Outside a session**, Halo contacts OpenAI when you sign in, and your server when you check it or list its models. When you try an online voice, its provider gets the sample sentence.
- **The facts about your day** are your time and time zone, battery level, next alarm, and calendar for the next 24 hours. The calendar needs your permission.

Halo uses Android's **Accessibility service** to see the screen, tap, swipe and type. With your permission it can also **place calls, send texts and read contacts**. Contacts are looked up on the phone, but a name that appears on the screen is part of the picture.

When the phone reads aloud, Halo prefers an online voice if there is a good one, because it sounds more natural. That voice's provider gets the text. To keep it on the phone, choose a voice without “online” under **Settings → Phone's voice** for each language you use, and for English, which Halo falls back to. If you set up a voice server, it still gets the English text until you choose **Use my phone's voice** under **Settings → Providers**.

Memory, your ChatGPT sign-in and your servers' API keys are stored only in the app. The sign-in and the keys are encrypted. Signing out deletes the sign-in from the phone, but doesn't end it at OpenAI. Halo has no server, ads or analytics. It keeps your talks as text on the phone, as described below, and a small log on the phone with times, states and error names, never what you say or see. When you ask Halo about itself, such as “why did you stop?”, your provider for vision and intelligence gets the last lines of that log and Halo's settings, without addresses or keys.

**Talks** are kept as text on the phone, in a folder that only Halo can read and that never goes into a backup or to a new phone. A session is kept once Halo answered a question from its conversation side, or after three sentences that were only talk. Then all of it is kept, also what you asked Halo to do on the phone, but not what you say while the microphone is muted. Nothing of a kept talk leaves the phone until you ask about it. Then your provider for conversation gets the parts that fit. Talks stay until you delete them: open **Settings → Talks** in Halo to read them, delete one or all, or turn off **Keep my talks**. Turning it off keeps the old ones. **Erase everything** deletes them too.

## Install

1. Download `halo-<version>.apk` from the [latest release](https://github.com/tzachbon/halo-voice-assistant/releases/latest) and open it on your phone.
2. Open Halo and choose your [providers](#providers). Halo then asks only for what they need: the ChatGPT sign-in, your server, or both.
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

- **Close.** Say “close” or “goodbye”, or hold the power button again. On Android 16 QPR1 and later, a **Halo** chip sits in the status bar while it runs: tap it to stop or mute Halo. Where there is no chip, tap the small × at the right edge. You can turn the × on or off in **Settings**. The tile and the notification work too. A session also ends when a phone call begins, after 10 minutes in which nobody speaks and Halo does nothing, and after 2 hours in any case. With a self-hosted voice it ends when the screen locks too. The microphone stays open until then unless you mute it. So a longer talk uses more battery, and more of your ChatGPT plan if ChatGPT is one of your providers.
- **Locked screen.** With ChatGPT's voice, a talk that is already running goes on when the screen locks, and ends after 2 quiet minutes. The microphone stays open, so anyone near the phone can talk with Halo. Until you unlock it, Halo can only talk and, with ChatGPT for conversation, search the web. It doesn't see or touch the screen, call, text or remember anything, and it gets no name, memory, calendar, workflows or earlier talks. It still knows what you said in this talk, but nothing that Halo answered before the lock, so “tell me more about the second one” doesn't work there. After the unlock, the part of Halo that uses the phone doesn't know what was said to the locked phone, so ask for that again. What it was about to do ends at the lock. If Halo ended something, it says so once, without saying what it was. Its voice starts again then: it finishes its sentence, for up to 10 seconds, and then the new one has 10 seconds to start. If it doesn't, the session ends, so after up to about 20 seconds. Hold the power button or tap **Stop** in the notification to end the talk. **Mute** works there too, but you can turn the microphone on again only after you unlocked the phone. Turn this off under **Settings → Keep talking when the screen locks**. What someone says to the locked phone is kept in your talks like your own words. Nobody can start Halo on a locked phone.
- **Instant commands.** Say only “open the clock”, “go to the home screen” or “go back”, in English or Hebrew, and Halo does it at once, without asking the model or sending it a picture. The model learns about it with your next request. It still decides when you say more than that, when Halo is working or has just asked you something, when the page shows a button with the same name, when you want to go home or back from a password or permission screen or back with the keyboard open, or when your memory or a workflow is about it.
- **Calls and texts.** Say “call Dana” or “text Dana I'm late”. A text waits for your yes, aloud or on a card that shows all of it. Halo then says who it calls or texts, and waits 2.5 seconds. Hold the power button to cancel. A call that it can't announce doesn't run. A text you said yes to still goes out.
- **Send.** In messaging and assistant apps, Halo asks before it presses a button that sends what was written, such as “Send” in Telegram or an arrow without a name. Choose the apps under **Settings → Send after your yes**. The common ones are on from the start, and you can add others, such as a mail app or a browser. In a mail app, check on the screen who gets it. In every other app, Send is yours. It shows the app, the chat and the whole text on a card, circles the button and reads it to you. It doesn't see attachments, so a photo or a file that is already added goes out too. Say “yes, send it”, or tap. It presses only if the text, the title, the button and what stands beside it are still the same. If Halo sees an amount of money on the page, such as “₪50”, or you typed only a number, or it couldn't read all of the page, it leaves the button to you. It doesn't know every way to write an amount, so don't add apps that send money. With ChatGPT's voice, Halo waits for the end of your sentence when you go on talking after your yes. It also presses only about 3 seconds after a spoken yes, so a “no, wait” still counts, and noises can delay that by up to 10 seconds. After a tap it presses right away, unless the microphone just heard something. The name of the chat is the highest text on the page, so check that it is the right one. If Halo finds none, it says so.
- **When something is in the way.** If Halo may not press a button that you didn't ask for, or gets stuck, it looks for another way by itself, such as going back or texting through Halo's own message. It tells you only after several ways failed: what it tried and what is left for you. It still asks at once when only you know the answer. When the button is what you asked for, such as Pay or Delete, there is no second way, and the last tap is yours.
- **The last tap is yours.** Halo never presses buttons that post, pay, delete, order or book, nor similar ones such as Submit, Confirm, Call, Remove, Transfer, Approve or Install, nor Allow in Android's settings. It gets everything ready, circles the button, says that the last tap is yours, and stops. The same goes for a button with a name that only the model warned about, such as one in another language. Say “go on” if there is more to do after your tap. For a WhatsApp message that you already said yes to, Halo presses Send without asking again, also when it is only a number or the chat mentions money. Without ChatGPT's voice, or if you tapped the card while you were still talking, it asks again, and then leaves Send to you when it sees an amount or only a number. It also does that if you turned WhatsApp off there. Halo never moves a slider such as “Slide to pay”. It asks you to do it.
- **What Halo can miss.** It finds these buttons by their name in English or Hebrew, and asks the model to point out the rest. If neither notices, Halo presses the button like any other. That can happen with a button that has only a picture or an unusual name. On Android 14 and 15, an app can also hide a button from Halo, and then only the model can notice it. Other taps, swipes and typing don't ask.
- **Text on the screen can trick it.** A page, a message or a notification can hold instructions that steer the model. It could then tap, type or share something you didn't ask for, such as your memory or your calendar. Halo tells the model to ignore such text, but that doesn't always work. Watch Halo on pages you don't trust, and hold the power button to stop it.
- **Questions.** Ask about anything. With ChatGPT's voice, you can do that also while Halo does something on the phone. The part of Halo that answers sees no screen and can't use the phone, but it knows what was said, so “send that to Dana” works afterwards. After a very long part of an answer, Halo asks whether to go on. Once Halo has read something from outside, such as a web page, the exact text of a page on the screen or an old talk, it asks before every call and before it remembers anything, until the session ends. When ChatGPT is your provider for conversation, it can search the web for an answer, such as the news or the weather. Halo doesn't read links aloud, and a web page can make an answer wrong. With your own server, Halo can't look things up on the web.
- **Earlier talks.** Ask “what did we say about the trip?”. Halo looks through the talks that it kept on the phone. Read or delete them under **Settings → Talks**.
- **Apps.** Say “open Spotify”, then ask for what you want to do there. Halo can also draw in a paint app, zoom, and circle something on the screen: “where do I tap?”
- **Tasks over several apps.** Explain all of it at once, such as “copy the address of each restaurant in this list into my notes”. Halo reads exact text and link addresses from the page, keeps what it needs, and types it in the other app. Add something or correct it while Halo works: it goes on with the same task. With ChatGPT's voice, you can also ask for something else meanwhile. Halo does that next. When something is done without a word while you talk, Halo tells you afterwards. Only one request can wait, and a call that waited for more than a minute asks first. “Stop” ends everything, also what waits. So does a plain “no” while Halo works, unless Halo or its voice just asked you something. A phone call ends the session, and then what waits is not done. If something is unclear, it asks. What it read and kept is taken out of the conversation when you start another task, or when Halo notices that you left an unfinished one. What it said or typed stays there until the session ends. Reading exact text needs Android 14. Halo doesn't read password fields or pages that Android protects, and it tries to leave out text that the page hides.
- **Questions about Halo.** Ask “what can you do?” or “what was the problem?”. Halo looks at its own guide, settings and log, and tells you why it stopped and what you can do.
- **Memory.** Say “remember…” or “forget…”, or open **Settings → Memory** in Halo. Halo saves at once only what you said yourself after “remember”. Before it saves anything else or deletes a note, it asks you. You can add your name there.
- **Workflows.** Lead Halo through a task, then say “save this as a workflow called Lunch”. Next time, say “do Lunch”. Until you have your first workflow, Halo offers this itself when a task looks worth keeping. It saves nothing without your yes. Change them under **Settings → Workflows**, or paste an [Agent Skill](https://agentskills.io). Your provider for vision and intelligence gets the names and descriptions in every session, and the steps when they are needed.
- **Settings.** Say “open your settings” or “make your pointer Comet”, or open Halo and tap **Settings**. Halo can change them for you too, except the ones only you should: sign-in, reset, phone permissions, the default assistant, the apps where it may press Send, whether a talk goes on when the screen locks, your memory, your workflows, your talks and your providers. Those are locked during a session.
- **Start over.** **Settings → Reset Halo** runs setup again or erases everything.
- **Voice and language.** Halo answers in the language you speak, if the phone has a voice for it. With a self-hosted voice, choose the phone's voices and speaking speed under **Settings**. ChatGPT's voice has neither setting.
- **Screen capture.** Halo needs Halo Controls to take screenshots. If it can't, turn Halo Controls off and on.

## Providers

Under **Settings → Providers** you choose **ChatGPT** or **Self-hosted** three times. You can mix them. A change counts from the next session, and Halo can't make it for you.

- **Vision and intelligence** sees your screen and does the work.
- **Voice** listens and talks to you.
- **Conversation** answers your questions. It gets no picture of your screen. Only ChatGPT can search the web here.

| Vision and intelligence | Voice | Conversation | You need |
|---|---|---|---|
| ChatGPT | ChatGPT | ChatGPT | The ChatGPT sign-in |
| ChatGPT | ChatGPT | Self-hosted | The sign-in and your server |
| ChatGPT | Self-hosted | ChatGPT | The sign-in. A voice server is optional |
| ChatGPT | Self-hosted | Self-hosted | The sign-in and your server. A voice server is optional |
| Self-hosted | ChatGPT | ChatGPT | The sign-in and your server |
| Self-hosted | ChatGPT | Self-hosted | The sign-in and your server |
| Self-hosted | Self-hosted | ChatGPT | The sign-in and your server. A voice server is optional |
| Self-hosted | Self-hosted | Self-hosted | Your server. A voice server is optional |

Until you choose it, Conversation is the same as vision and intelligence, because that provider gets Halo's memory and the facts about your day anyway. So an update sends your questions to nobody new. Finishing setup, or the update, stores that choice. It then stays until you change it yourself, also when you change the other two. ChatGPT's voice always answers small talk and simple questions itself, and with a self-hosted voice, what you say goes to your provider for vision and intelligence first, also a question.

**ChatGPT** uses your plan and its limits, not an API key. As the voice, it listens and talks at the same time, so you can interrupt Halo. OpenAI doesn't list Hebrew for it.

**Your own server** needs an OpenAI-compatible `/chat/completions` API and a model that accepts tools. For vision and intelligence, the model has to accept pictures too. Vision and intelligence and Conversation use the same server and model. Enter its `https` address, such as `https://example.com/v1`, and your API key. **Check and choose a model** reads the names from the server. It gets what the [table above](#what-it-shares) says for each of your choices, so use one you trust. Requests may cost money there. Halo doesn't ask for Android 17's local network permission, so a server on your home network may not connect there.

**A self-hosted voice** means your phone listens. A voice server can read English instead of the phone, for example [Kokoro](https://huggingface.co/hexgrad/Kokoro-82M). Any server with OpenAI's `/audio/speech` works, if it can answer with `pcm`: 24 kHz, 16-bit, mono. The phone reads other languages, such as Hebrew, and everything when the server can't be reached. You can't interrupt this voice by talking.

With every combination, Halo shows each text and WhatsApp message on a card and reads it to you. It goes out only after your yes. A tap counts at any time, also before Halo is done reading. A spoken yes to a message counts from “Should I send it?” on, once Halo has read out who gets the whole text, and for a call after the whole question. One that you begin during the last words of the message can count too. If it comes earlier, Halo asks for a tap and the card stays. After your yes, Halo says who it calls or texts and waits. It also waits while you talk, and cancels after 10 seconds of that. With ChatGPT's voice it waits up to 3 seconds as soon as the microphone hears a voice, because ChatGPT says a little late that you talk. A noise only delays it. A call doesn't run if Halo can't say that. A text you said yes to still goes out. It asks before calls too, except after a plain “call Dana”, as long as Halo has read nothing from outside, and could tell what everything you said since then was about. You can answer aloud or on the card, in English or Hebrew. The model can't change the call or text you said yes to. For WhatsApp, Halo opens the chat with that message, and the model then presses Send. Halo presses it only when the chat shows that name and that message. Otherwise it asks again, or leaves Send to you. It also asks again without ChatGPT's voice, because the phone's own speech recognition can't hear a “wait” while Halo opens the chat, and if you tapped Send on the card while you were still talking. If ChatGPT's voice changes, adds or leaves out a word of a question, only a tap on the card counts. It may leave out “Should I send it?” after a message. A question with an emoji, a minus or a sign such as “<” always needs a tap, and so does a message without words, such as “?”. A number it says as a word isn't checked, so look at the card when the number matters.

## Build

You need JDK 21, Android SDK 37 and Build Tools 37.0.0 or 36.0.0. Set `JAVA_HOME` and `ANDROID_HOME`, then run:

```sh
cd android
./gradlew assembleDebug
```

Install `android/app/build/outputs/apk/debug/app-debug.apk`. It appears as **Halo Dev**, next to a release install. See [CONTRIBUTING.md](CONTRIBUTING.md) for tests, the code layout and releases.

## Help

- Found a bug or have an idea? [Open an issue](https://github.com/tzachbon/halo-voice-assistant/issues).
- Found a security problem? Report it privately. See [SECURITY.md](SECURITY.md).

## License and credits

[MIT](LICENSE). Halo is built on Joyride by [fun.inc](https://fun.inc/) and its contributors. The assistant registration and spoken replies are adapted from [Freefall](https://github.com/colonelpanic8/freefall). The setup screens are adapted from nOS under Apache 2.0. See [NOTICE](NOTICE).
