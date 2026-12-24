# Halo for iPhone

**Not ready to use.** This folder is the start of Halo for iPhone. For now it is [Mobile Dive](https://github.com/PallavAg/mobile-dive) by PallavAg under Halo's name. It can already control an iPhone by voice, but it has none of Halo's own safety checks yet: it doesn't look at the name of a button before it presses it. There is no download. Use [Halo for Android](../README.md) or [Mobile Dive itself](https://mobile-dive.web.app/).

| | Android | iPhone |
|---|---|---|
| Install | [Release page](https://github.com/tzachbon/halo-voice-assistant/releases/latest) or Obtainium | Only by building it yourself |
| Start | Power button | Control Center or Action button, then **Share Entire Screen** every time |
| Tap, type, swipe, open apps | Yes | Yes |
| Your own server | Yes | No, OpenRouter only |
| Asks before Send, leaves Pay and Delete to you | Yes, by the button's name | **No.** Only the model decides |
| Memory, workflows, calls and texts by contact | Yes | Not yet |

## What it needs

- An iPhone with iOS 27 or later, and Developer Mode
- A Mac with Xcode 27.3 and a **paid** Apple developer account. The app contains a local VPN, and Apple doesn't let free accounts sign one.
- For now, a ChatGPT account with Skydive access, or OpenRouter

At every start, iOS asks what to share. Choose **Share Entire Screen**. The local VPN only connects the iPhone to itself, but iOS turns off any other VPN, such as Tailscale, during setup, connection checks and sessions. The exception is a VPN that can carry the connection itself, see [Keep your own VPN](Docs/Troubleshooting.md#keep-your-own-vpn).

## Build

See [Docs/Development.md](Docs/Development.md). Every pull request that changes this folder is tested and built on GitHub, without signing.

## What it shares

During a session:

- **OpenAI** gets your voice, what you write to Skydive, and your entire screen, with notifications and every app you switch to. The sign-in can appear as Codex.
- **With OpenRouter instead**, your voice goes to ElevenLabs. Pictures of your screen, your words and the steps go to the company that runs the model you chose. All of it passes through OpenRouter.

Outside a session:

- **OpenAI** is contacted when you sign in and to keep the sign-in valid.
- **OpenRouter** is contacted when you connect it, and for its list of models and your balance. **Test** sends the chosen model a drawn keypad and your own extra instructions, never your screen.
- **GitHub**, or jsDelivr if GitHub can't be reached, gets a download request if the iPhone still needs Apple's control files. **Apple** then gets device identifiers to approve them.
- **Hugging Face** gets a download request if you turn on **Speak replies**. The voice then runs on the iPhone.

Pairing, sign-in and keys are in the iPhone's Keychain. The app keeps a small log with states, times and counts, never sound, pictures or text. This project runs no server for it.

## Where things are

| Path | Contents |
|---|---|
| `iOS/App/` | The app, in Swift |
| `iOS/Native/` | Rust functions that the app calls to reach the iPhone's own developer services |
| `iOS/Vendor/` | Libraries with their own licences |
| `iOS/Route/`, `iOS/Controls/` | The local VPN and the Control Center button |
| `Tests/`, `Tools/` | Checks and build scripts |
| `Docs/` | Mobile Dive's notes. Some still use its name and describe its own versions |

Internal names such as `MobileDive` and `Flight` stay, so that updates from Mobile Dive can still be merged:

```sh
git subtree pull --prefix=ios https://github.com/PallavAg/mobile-dive.git <commit> --squash
```

Merge a pull request with such an update with a merge commit. A squash or rebase breaks the next update.

## License

Unlike the rest of this repository, this folder is under the [Apache License 2.0](LICENSE), like Mobile Dive. Its parts have their own licences. See [NOTICE](NOTICE).
