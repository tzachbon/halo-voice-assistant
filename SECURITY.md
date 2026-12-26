# Security

Halo can see the screen, control the phone, place calls and send texts, so please report security problems privately.

**[Report a vulnerability](https://github.com/tzachbon/halo-voice-assistant/security/advisories/new)** through GitHub. Don't open a public issue.

Include the Halo version, the Android or iOS version, the steps, and what an attacker could do. Leave out sign-in codes, tokens and other people's details.

Only the [latest release](https://github.com/tzachbon/halo-voice-assistant/releases/latest) gets fixes.

Examples of what to report:

- Another app, a web page or something on the screen starts a session, or makes Halo call, text or share data.
- A call or text runs without your yes or your own words, or a call runs without Halo saying who it calls.
- Halo sends a message without your yes, or another text than you said yes to. It can't see attachments, and the README says so.
- Halo presses a button that is named Post, Pay, Delete, Order or Book, or presses Send in an app that isn't chosen under **Settings → Send after your yes**.
- Halo keeps recording or sharing after a session ends.
- The ChatGPT sign-in, a server's API key or Halo's memory leaks out of the app.

Text on the screen can trick the model that Halo uses, and Halo can't fully prevent that. The [README](README.md#use) says what can happen. Please do report it when such a text gets past one of Halo's own checks: a call or a message without your yes, a button that Halo leaves to you, or a change to its memory without your words or your yes.

**iPhone:** the app in [`ios/`](ios/README.md) is an early copy of Mobile Dive and doesn't have Halo's checks yet. That it presses Send, Pay or Delete when its model decides to is known. Please report other problems in it here too.

What Halo shares by design is listed in the [README](README.md#what-it-shares). Report problems in ChatGPT or Skydive itself to OpenAI.
