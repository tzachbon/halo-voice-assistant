# Halo for iPhone

**Not ready to use.** This folder is the start of Halo for iPhone. For now it is [Mobile Dive](https://github.com/PallavAg/mobile-dive) by PallavAg under Halo's name. It can already control an iPhone by voice, and it looks at the name of a button before it presses it. That check is new and hasn't been measured on many apps yet, so keep it away from payments. There is no download. Use [Halo for Android](../README.md) or [Mobile Dive itself](https://mobile-dive.web.app/).

| | Android | iPhone |
|---|---|---|
| Install | [Release page](https://github.com/tzachbon/halo-voice-assistant/releases/latest) or Obtainium | Only by building it yourself |
| Start | Power button | Control Center or Action button, then **Share Entire Screen** every time |
| Tap, type, swipe, open apps | Yes | Yes |
| Your own server | Yes, chosen separately for vision and voice | Yes, for both together |
| Asks before Send, leaves Pay and Delete to you | Yes, by the button's name | Yes, by the button's name. New, and it leaves more to you than on Android |
| Memory and workflows | Yes, also by voice | Yes, on their pages in Settings |
| Calls and texts by contact | Yes | Not yet |

## What it needs

- An iPhone with iOS 27 or later, and Developer Mode
- A Mac with Xcode 27.3 and a **paid** Apple developer account. The app contains a local VPN, and Apple doesn't let free accounts sign one.
- A ChatGPT account with Skydive access, or your own server with an OpenAI-compatible `/chat/completions` API and a model that accepts pictures and tools. The server has to be reachable without another VPN

At every start, iOS asks what to share. Choose **Share Entire Screen**. The local VPN only connects the iPhone to itself, but iOS turns off any other VPN, such as Tailscale, during setup, connection checks and sessions. The exception is a VPN that can carry the connection itself, see [Keep your own VPN](Docs/Troubleshooting.md#keep-your-own-vpn).

## Build

See [Docs/Development.md](Docs/Development.md). Every pull request that changes this folder is tested and built on GitHub, without signing.

## What it shares

During a session:

- **OpenAI** gets your voice, what you write to Halo, and your entire screen, with notifications and every app you switch to. The sign-in can appear as Codex.
- **With your own server instead**, it gets your words as text and pictures of your screen. The iPhone turns your voice into text itself. A voice server, if you connect one, gets Halo's English answers.
- Either one also gets what you saved under **Memory** and **Workflows**.

Outside a session:

- **OpenAI** is contacted when you sign in and to keep the sign-in valid.
- **Your own server** is contacted when you check or save it. Saving sends the model a drawn keypad, never your screen.
- **Apple** gets a download request for speech recognition in your language, if you use your own server.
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
