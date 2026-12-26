# Security

Halo can see the screen, control the phone, place calls and send texts, so please report security problems privately.

**[Report a vulnerability](https://github.com/tzachbon/halo-voice-assistant/security/advisories/new)** through GitHub. Don't open a public issue.

Include the Halo version, the Android version, the steps, and what an attacker could do. Leave out sign-in codes, tokens and other people's details.

Only the [latest release](https://github.com/tzachbon/halo-voice-assistant/releases/latest) gets fixes.

Examples of what to report:

- Another app, a web page or something on the screen starts a session, or makes Halo call, text or share data.
- A call or text runs without your yes or your own words, or a call runs without Halo saying who it calls.
- Halo sends a message without your yes, or another text than you said yes to. It can't see attachments, and the README says so.
- Halo presses a button that is named Post, Pay, Delete, Order or Book, or presses Send in an app that isn't chosen under **Settings → Send after your yes**.
- Halo keeps recording or sharing after a session ends.
- A watch or another app reaches Halo on the phone while **Settings → Halo on your watch** is off, or one that isn't yours reaches it at all.
- A watch without a PIN or pattern, or one that is locked, gets anything personal or makes Halo act on the phone.
- On a locked phone, a session from the watch shows, reads or touches the screen, or does so after you unlock it without a new request.
- In a talk without a watch, Halo does anything on a locked phone but talk and search the web, or tells what it knows from your phone, memory, calendar, workflows or an earlier talk, or repeats what it answered before the lock. After the unlock, words that were said to the locked phone make Halo call, send or tap something. A talk that was running goes on after the lock by design, and what the user said in it stays known there, but not what Halo answered. A web search there can give away those words of the user, and nothing else that Halo knows. The README says so, and the user can turn it off.
- The ChatGPT sign-in, a server's API key or a kept talk leaks out of the app, or Halo's memory goes anywhere the README doesn't name.
- Someone reads, changes or deletes the cloud copy of another Halo user. [`firestore.rules`](firestore.rules) must prevent that.
- Halo opens, changes or deletes your kept talks by itself, or a talk comes back after you deleted it.

Text on the screen can trick the model that Halo uses, and Halo can't fully prevent that. The [README](README.md#use) says what can happen. Please do report it when such a text gets past one of Halo's own checks: a call or a message without your yes, a button that Halo leaves to you, or a change to its memory without your words or your yes.

When ChatGPT is the provider for conversation, it can search the web for an answer, and OpenAI can pass the search words on to other search services. A web page can make that answer wrong, or try to trick ChatGPT into giving away something it knows, such as a note from Halo's memory or something from an earlier talk, in its next search or in an address that it opens. Halo can't fully prevent either. Please do report it when anything that such a search found, other than what Halo said aloud, reaches the side that uses the phone.

Halo keeps talks as text in a folder that only the app can read, never in a backup, until you delete them. They are not encrypted beyond Android's own storage encryption. When you ask about an earlier talk, your provider for conversation gets the parts that fit.

What Halo shares by design is listed in the [README](README.md#what-it-shares). Report problems in ChatGPT or Skydive itself to OpenAI.
