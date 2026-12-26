# Changelog

Versions up to 0.1.27 are Joyride releases, before Halo.

## 0.15.0

- New: with ChatGPT's voice, you can go on talking with Halo and ask it anything while it works on the phone. The task goes on meanwhile.
- New: choose who answers your questions, ChatGPT or your own server, under **Settings → Providers → Conversation**. Until you choose, it is the provider that also does the work.
- New: from your watch, Halo can also control music, volume and the flashlight, read your calendar and add to it after your yes, while your phone is locked. Alarms and timers still need the phone unlocked.
- Changed: with ChatGPT's voice, work begins when you finish your sentence. A drawing starts about a second later than before.
- Changed: after Halo has read something from outside, such as a web page or your calendar, it asks before each call and before it remembers something new, until the session ends. If Halo reads any events coming up in the next 24 hours when a session starts, it asks before every call and every new note for that whole session.
- Changed: with ChatGPT's voice, a small ChatGPT model also gets most of your sentences as text, with the request that Halo works on and the two lines said before it, to tell whether it is work for Halo.
- Changed: with ChatGPT's voice, only a stop ends a task, such as “stop”, “never mind” or “stop, don't send it”. “Don't add milk, add oat milk” changes the task and keeps the rest. “Wait” holds it until you say “go on” or ask for something.
- Safer: with ChatGPT's voice, “stop”, “never mind” and “don't call Dana” also end a contact search and an agreed press on Send. The other voices don't hear you while Halo works.
- Safer: a plain “call Dana” or “remember …” asks first when it answered a question of Halo's, or when you said something else after it, except thanks or “how far are you?”.
- Fixed: in the source code, a Halo user that you delete stays deleted, so no other phone uploads your data again. If Halo can't tell whether a deletion worked, it says so and tells you how to finish it. This release still leaves the login out, so nothing changes in the app that you install.

## 0.14.0

- New: Halo can do longer tasks over several apps. It reads exact text and links from the page, keeps what it needs and types it in the other app.
- New: when something is in the way of a message or a simple request, Halo goes back or takes another way by itself. When it doesn't know every word of your request, it leaves the button to you at once, except the Send button of a message. The buttons it knows for paying, posting, deleting, booking and calling stay yours on every way.
- New: ask “How far are you?” or “What's done?” at any time. Halo tells you and goes on with its work. The question answers no card and stops nothing, except with the voice on your phone: there, a Hebrew question right after “Texting Dana” cancels the text, because a “לא” before it can get lost.
- New: alarms, timers, music, volume and the flashlight work without opening an app.
- New: ask Halo about any day in your calendar, and add events by voice. Halo says which calendar it takes, waits for your yes and until you finish talking, and then adds it only there.
- New: talk to Halo on a Wear OS watch, also while your phone is locked. It is off until you turn on **Settings → Halo on your watch**, and nobody has tried it on a real watch yet.
- New: the source code has a login with Google or email, so your name, memory and look can follow you to another phone. This release leaves it out.
- Safer: with ChatGPT's voice, a “no, wait” also counts when you say something else right after it. Texts, calls and agreed presses wait until the words of every sentence have arrived. If words never arrive, Halo cancels what waits after 10 seconds, and you have to ask again.
- Safer: with ChatGPT's voice, “hold on”, “hang on” and “חכה” stop a call that Halo is still preparing.
- Safer: with ChatGPT's voice, a plain “call Dana” or “remember …” asks first when you already said something else before the request arrived.
- Safer: when one noise after another keeps a text, call, agreed press or calendar entry waiting for 10 seconds, Halo cancels it and tells you, because the last noise could be a “no”. For a WhatsApp message it asks again. Before, it went out.
- Safer: after Halo left a button to you, it doesn't tap, swipe or draw on a button without a name in that app, until you say something else.
- Changed: with the media volume at zero, a call shows a card and waits for your tap.
- Faster: when an answer has several actions, Halo goes home, opens an app or highlights something while the rest is still being written.
- Fixed: when you added or corrected something while Halo worked, it forgot the rest of the task. Halo now keeps a list of the parts of a long task, and a correction changes only the part it is about.
- Fixed: ChatGPT's voice could say that it doesn't know what you mean while Halo was working. It now hears how far the task is. It doesn't get the names of the parts or anything from your screen.
- Fixed: when you said several things quickly one after the other, a new request could begin before the old one had stopped.
- Fixed: Halo could drop the first part of what you said when the sentence had a “no” or “not” in it.
- Fixed: Halo couldn't type right after it tapped a field.
- Fixed: “open Google Maps” could open it twice, and “search for it” could search the web, when your words arrived late.
- Fixed: you can remove the voice on your phone, 314 MB, also after you chose another voice. Starting Halo again right away no longer finds too little memory because of the last session.

## 0.13.6

- New: “open the clock”, “go home” and “go back” run at once, in English and Hebrew, without asking the model. Anything longer or unclear still goes to the model, and what you taught Halo comes first.
- New: a voice that works on your phone. Under **Settings → Providers → Voice**, choose **On this phone** and download 314 MB over Wi-Fi. Halo then listens in English and Hebrew without ChatGPT and without a server, and no sound leaves the phone. What you say still goes as text to your provider for vision and intelligence. It needs a 64-bit phone with about 6 GB of memory or more. You can stop the download and remove the files again.
- Not tried on a real phone yet: this voice passed its tests with recorded sentences on an emulated phone. Its microphone part and its files for real phones have never run. If it doesn't work, switch back under **Settings → Providers → Voice**.
- Hebrew with this voice is much weaker than English, and it can miss a “לא”. So the only spoken Hebrew yes is a plain “כן”, and after anything less clear only a tap on the card counts. Halo also asks before every call and every note in Hebrew. A “כן” that you take back in the same breath can still count, so a tap is safer.
- Changed: the download of the app is about 1 MB bigger. Android now unpacks parts of it, so the installed app takes more room.
- New: After ending a session, tap **Settings > On this phone > Copy last session log** to share recent timings without your words or screen contents.
- Fixed: Halo opens Google Maps even when Android calls it Maps or מפות. After an app fails to open, “search for it” checks the phone again.
- Faster: a new request can start while the old connection closes. Halo also draws strokes faster.
- Safer: Halo finds buttons and fields that an app puts as classic Android views into a page made with Jetpack Compose, such as Google's pay button. Before, only the model could notice them.
- Safer: when an app doesn't say which of two overlapping buttons is on top, as with Flutter, Halo leaves Send to you.
- Safer: Halo presses Send only when no other button can lie on top of it, whatever that button is called.
- Safer: a message with a line or field without words needs a tap, such as a mail with only “?” below its subject.
- Safer: when a late “Texting Dana” starts or more words arrive, Halo restarts the 2.5-second cancellation timer and adds a second for the audio to catch up. The audio can sometimes lag longer.
- Safer: a “thanks” in the same moment as a tap on Send no longer skips the second question for a WhatsApp message.
- Fixed: with ChatGPT's voice, Halo could drop a call when the voice said something else right after “Calling Dana”.

## 0.13.3

- Safer: a button with a name that only the model sees as critical, such as “Kaufen”, is yours again. In 0.13.2, Halo could ask and then press it.
- Changed: Halo presses Send after your yes only in messaging and assistant apps, such as Telegram and ChatGPT. Add others under **Settings → Send after your yes**. In 0.13.2 it could do that in any app, also in one that sends money.
- Safer: Halo recognizes many more amounts of money, also inside a sentence such as “You send $50.00”, and then leaves Send to you. It does the same when only a number was typed. A WhatsApp message that you already said yes to with ChatGPT's voice still goes out, also with an amount or only a number.
- Safer: Halo leaves more pay buttons to you, such as “Agree and pay” below “Subtotal ₪89”, and “Ready? Go to checkout”.
- Safer: when you tap Send on the card in the middle of a sentence, Halo waits for its end. “No wait” takes the yes back. For a WhatsApp message it asks again. The phone's own speech recognition also listens again after your yes, until Halo has pressed. It can't do that while Halo opens a WhatsApp chat, so without ChatGPT's voice Halo asks once more there.
- Safer: Halo doesn't press Send when the text moved to another field after your yes, such as from the subject to the message.
- Safer: Halo asks before it presses “Reply” when something is written.
- Safer: Halo leaves Android's question whether an app may delete your photos to you, and buttons such as “Resend”, “Reply all”, “Clear chat”, “Cancel trip”, “השלם את ההזמנה” and prices, such as “US$4.99”, “Unlock for $4.99” and a “$” beside a “4.99”.
- Safer: when two buttons lie in the same place and one of them is critical, such as Delete over Send or Reply over Send, both are yours. A swipe that starts there is refused too.
- Safer: Halo checks right before every touch that no other window came to that place, such as on a split screen.
- Safer: Halo saves something without asking only when it is exactly what you said. The model can't turn -50 into 50 or “O+” into “O-”, or leave out the “and a half” after “42”, and it is saved with your capitals, because “5 mW” is not “5 MW”. So Halo asks before it saves only “I'm vegan” from “remember that I'm vegan and find me a restaurant”.
- Safer: Halo leaves most invisible characters out of what it writes for you, such as Unicode tags. A web page could have hidden a text in them. The ones that most emoji and some languages need stay. The flags of England, Scotland and Wales turn into a black flag.
- Fixed: Halo dropped a text that you had said yes to when ChatGPT's voice added words to “Texting Dana”. It now goes out, and you still have 2.5 seconds to cancel after its last word.
- Changed: a spoken yes to a message counts from “Should I send it?” on, once Halo has read who gets what. You don't have to wait for the end of that question. Before, Halo took an early yes for something new and asked again. A yes that you begin during the last words of the message can count too. If a yes comes earlier than that, or once more after Halo asked for a tap, the card stays and a tap on it counts.
- Safer: with ChatGPT's voice, a “no, wait” now counts from the moment you begin to say it. ChatGPT reports up to about 2.4 seconds late that you talk, so a text, call or press could go out before that. Halo now waits up to 3 seconds when its microphone hears a voice. So Halo presses Send about 3 seconds after a spoken yes. After a tap it presses right away, unless the microphone just heard something. A noise can delay it for up to 10 seconds. Over music, or right after another sound during that wait, a “no” counts only once ChatGPT reports it.
- Safer: with ChatGPT's voice, a “no, wait” in the very moment after you tap Send or Call on the card stops that too.
- Safer: when Halo asks to press Send and finds no name on the page, it says so. Before, it left that out.
- Safer: a message without words, such as “?”, needs a tap, because a voice can leave it out.
- Safer: Halo checks the exact places where the fingers of a zoom land, and looks at the window once more right before it presses Send.
- Fixed: “send, I said” and “I said yes” are a yes.
- Fixed: after a no, Halo could say “Cancelled” although the message was already out. It now says “Okay, I stopped”.
- Fixed: “press it” is a yes when Halo asks whether to press a button.
- Fixed: a card could leave out a field, such as a website that you typed in.
- Fixed: with the × at the screen edge turned on, Halo refused to zoom in on anything right beside it.

## 0.13.2

- New: ask Halo about itself, such as “what can you do?” or “what was the problem?”. It looks at its own guide, settings and log, and says why it stopped. Before, it only knew that something had failed.
- New: Halo presses Send for you after your yes. It shows the text on a card, reads it and waits for “yes, send it” or a tap. Before, it left every Send in an app to you. This also works for a button without a name, such as an arrow. Paying, posting and deleting stay yours.
- Fixed: when you talked while Halo was working, it could say that your server didn't answer. Halo had closed that connection itself.
- Safer: Halo leaves more pay buttons to you, such as “Agree and pay with Google Pay”, “המשך ושלם” and “תשלום”.
- Safer: Halo looks at a button once more right before it presses it, and checks both when one lies over another.
- Safer: Halo asks before it saves only a part of what you said, such as “allergic to peanuts” after “I'm not allergic to peanuts”.
- Safer: Halo now asks before it saves something in its memory that you didn't say yourself, and before it deletes anything there. A web page could make it save an instruction.
- Safer: Halo can no longer use its own **Memory** page during a session.
- Safer: Halo leaves “Agree and pay” to you also when the price is a separate text on the button, such as “89 NIS” or “$9.99 per month”.
- Safer: Halo leaves “Dial”, “Redial”, “Approve” and “Install” to you, and “Allow” in Android's settings.
- Fixed: a slow app on the phone could keep the ChatGPT sign-in from finishing.
- The app now has the licences of Joyride and Freefall in it.
- The README and the website now say that text on the screen can trick Halo, and what Halo contacts outside a session.

## 0.13.1

- Safer: Halo leaves more short buttons to you, such as “Yes, remove it”, “Tap to call”, “Continue and post” and “Place my order”.
- Safer: Halo again leaves long buttons with an amount to you, such as “Transfer $500 to Dana Levi from my checking account”. 0.13.0 missed them.
- Fixed: Halo stopped at a chat or a list row because of what someone wrote there, such as “Did you pay?”.
- Fixed: on a very long page with a video, Halo could try the same tap over and over.
- Safer: in WhatsApp, Halo presses only “Send” in the chat itself, after one complete look at the name and the message. The keyboard's Send key is yours.
- Safer: words that you say while Halo is still asking, such as “no, make it ten minutes”, close the question. A later yes needs a tap.
- Safer: a question where ChatGPT's voice adds a sign, such as “<”, needs a tap, and so does every kind of minus.
- Safer: Halo looks again when another app took a place on a split screen, or when a box was ticked meanwhile.
- Safer: the circle goes away when the time beside a button became another one.
- Fixed: a slow app could make Halo miss a tap on Stop for several seconds.
- Fixed: signing out right after a session could be undone by a late answer from OpenAI.
- Fixed: going back from the ChatGPT sign-in during the first setup could still open the browser.

## 0.13.0

- Changed: Halo no longer presses Send or Post in other apps. It gets the message ready, circles the button and leaves the tap to you. Halo can't be sure there who gets a message, or whether the button sends money. Calls, texts and WhatsApp messages still go out by themselves after your yes.
- Safer: in WhatsApp, Halo presses only a plain “Send”, and only in the chat with that name and that message.
- Safer: Halo knows many more buttons to leave to you, such as “Agree and pay”, “Go to checkout”, “Post comment”, “Book appointment”, “Close account” and “המשך לתשלום”.
- Safer: a line break at the end of a text can no longer send it in apps that send on Enter.
- Safer: the circle goes away when another item moves into its place, also when only its number is different.
- Safer: a message with a minus, a sign such as “<”, or any emoji needs a tap, and so does one where ChatGPT's voice adds a minus.
- Fixed: going back from a ChatGPT sign-in right after starting it could keep Halo from starting.
- Fixed: a very long page or a slow app could keep Halo busy for minutes. It now stops reading after 3 seconds, and leaves Send and any button it couldn't read to you.
- Fixed: the card no longer says “answer out loud” after Halo missed your answer.

## 0.12.0

- Changed: Halo no longer presses buttons that pay, delete, order or book, nor similar ones such as Submit, Confirm or Call, also not after a yes. It gets everything ready, circles the button and leaves the last tap to you.
- Changed: the same goes for a Send button next to an amount of money, and for a button that only the model warned about.
- Halo still asks before Send and Post. The card now shows only what your phone says is there, never the model's words.
- Safer: Halo finds more long button names, such as “Book now for tonight”.
- Removed: Joyride's old voice connection, which Halo no longer used. That is about 5,000 lines less.

## 0.11.6

- Safer: Halo asks again when anything on the page changed while its card was open: a new line, a ticked box or another card to pay with.
- Safer: what the model says about a button is only shown when the screen backs it. A price has to be the one on the button, or the only one on the page.
- Safer: “no” or “cancel” now also stops a call that Halo is still looking up.
- Safer: Halo asks before long buttons such as “Delete all photos from this device”, and never moves a long slider that sends or pays.
- Safer: a question with an emoji needs a tap with every voice, and with ChatGPT's voice a number can no longer be left out.
- Safer: a card always says that it pays, sends or deletes, also when the button has no name. If Halo can't check the price, it says so.
- Safer: “ends 19:00” is a time that must not change, and only “ends in 19:00” counts down.
- Fixed: a timer on the page, such as “Time left 04:59”, kept Halo from ever pressing a button you agreed to.
- Fixed: a card no longer says “answer out loud” when only a tap counts.
- Fixed: going back from a ChatGPT sign-in could keep Halo from starting for almost three minutes.
- Fixed: a card could stay open longer than 30 seconds after it was read.

## 0.11.5

- Safer: a swipe that ends beyond the edge of the screen can no longer press a button like Pay there.
- Safer: Halo asks again when two amounts on the page changed places, or when the time of a booking changed.
- Safer: with ChatGPT's voice, a message with an emoji needs a tap, because the voice skips it.
- Safer: Halo now reads the button's name for “Subscribe” and “Buy” too, and leaves out a model's “$.50” for a button that says “$50”.
- Safer: a question also closes when ChatGPT's voice says something else after words of yours that were no answer.
- Safer: Halo leaves out an amount from the model that isn't on the page, and also asks before long buttons such as “Confirm and pay with Google Pay”.
- Safer: an announced call or text is cancelled when you talk for more than 10 seconds.
- Fixed: Halo couldn't tap beside a number that keeps changing, such as the progress of a download.
- Fixed: muting while a question was read could close its card too early.
- Fixed: a ChatGPT sign-in that was left open in the browser could keep Halo from starting for almost three minutes, also with your own server for both.
- Fixed: muting again and again kept a card open.
- A voice server that answers with `audio/L16` is no longer used, because its sound would be noise. Halo asks for `pcm`.

## 0.11.4

- Safer: while you talk, an announced call or text waits. “Stop” counts even when you finish saying it after the 2.5 seconds are over.
- Safer: before Halo presses what you agreed to, it checks the whole page. If a total or a name changed anywhere on it, it asks again.
- Safer: with ChatGPT's voice, “.50” no longer counts for “50”, and a unit such as in “10mg” has to be said.
- Safer: Halo also doesn't draw over a slider such as “Slide to pay”, or move one that goes up or down. It leaves out what the model says in another currency than the button.
- Safer: a tap is skipped when a number beside it changed since Halo looked, or when a dialog came and went in between.
- Fixed: a swipe to a point outside the screen could end the session.
- Fixed: a card about a button named “Cancel” had two buttons with that name.
- Fixed: after a mute, a card could stay open for minutes.
- Fixed: after signing out, a setup that was closed halfway could go on with ChatGPT, although you had picked your own server.
- Fixed: a card could leave out what you buy when the button shows an amount.

## 0.11.3

- Safer: Halo shows and reads the whole label of a button. Long ones were cut off, so an amount at the end could look smaller than it was.
- Safer: with ChatGPT's voice, “$1.00” no longer counts for “$100”, and a question no longer counts when more words follow it.
- Safer: “stop Halo” now cancels an announced call or text at once, and “cancel” does so also when the text itself contains that word.
- Safer: as soon as you talk, your earlier yes to a WhatsApp message no longer counts.
- Safer: Halo doesn't ask about, or press, a button in a list that changed since it looked, and it notices when a recipient moved to another field.
- Safer: with ChatGPT's voice, “actually, call Robert” also stops the call to Dana when you began to say it before Halo announced the call. So does speech that Halo didn't understand.
- Safer: Halo leaves out what the model says about a button when it names another amount than the button does, and it never moves a slider such as “Slide to pay”.
- Fixed: a first setup that was closed halfway could go on with ChatGPT, although you had picked your own server. It now asks again.
- **Settings → Providers** now always shows what goes to whom.

## 0.11.2

- Safer: with ChatGPT's voice, a question counts only when it was read word for word. “Should I call Dana Smith?” no longer counts for “Should I call Dana?”, nor “10” for “100”.
- Safer: Halo always asks in its own words when it knows what a button does, and reads the button's label aloud, with its amount.
- Safer: your yes to a WhatsApp message counts only in the chat that Halo opened, and ends when you say something else.
- Safer: a question ends when another window comes up, and after an answer that Halo didn't understand only a tap counts.
- Fixed: anything new you say, such as “call Robert instead”, now stops the call or text that Halo just announced. It no longer waits for another request to finish.
- Fixed: a swipe that ends just beside a button like Pay could press it, and a tap could hit another row when a list changed while Halo was thinking.
- Fixed: “yes, change it” now counts when Halo asks to change a workflow.
- A voice server that is only busy is tried again. The speaking speed is shown only for voices that have one.
- Halo's own texts now say more exactly what goes to which provider.

## 0.11.1

- Safer: a spoken yes counts only for what Halo asked. “Delete it” no longer confirms a payment, and “keep it” no longer confirms deleting.
- Safer: Halo asks with what the button really does, also when the model words its question differently, and it checks that nothing you typed changed before it presses.
- Safer: with ChatGPT's voice, every word of a question has to be said before your spoken yes counts. Otherwise only a tap on the card does.
- Safer: after your yes to a WhatsApp message, Halo asks again unless the chat shows that person and that message.
- Fixed: “no, don't call Dana” or “cancel the call” now stops a call or text that is about to run. Before, only a bare “no” did.
- Fixed: a call you replaced while Halo was still looking up the contact could start.
- Halo now also asks before buttons such as “Confirm & pay”, “Order now ₪89” or “Call Dana Levi”.
- Fixed: a second tap in a list that had moved could hit another item.
- Fixed: when your ChatGPT sign-in has expired, Halo says so.
- Fixed: adding a workflow could silently replace one with the same name. The card now also shows its description.
- Fixed: people who had OpenAI voice with their own voice server now get ChatGPT as the voice, as before. If you already chose under **Providers**, nothing changes.

## 0.11.0

- New: Halo can **draw** a whole picture in one go, **zoom** with two fingers, **circle** something on the screen for you, and go straight to the home screen.
- Faster: Halo can tap several buttons from one look at the screen, if nothing changed in between. In a test with 13 requests it needed about half as many steps and a third less time.
- When nothing visibly changed after an action, Halo looks more closely before it says that it worked.

## 0.10.0

- New: **Settings → Providers**. Choose **ChatGPT** or **Self-hosted** twice: who sees your screen and does the work, and who listens and talks. Your current choices carry over.
- New: with ChatGPT for both, one sign-in is enough. ChatGPT talks to you in its natural voice, and a ChatGPT model uses the screen. This replaces **OpenAI voice**.
- With Self-hosted for both, Halo no longer asks for a ChatGPT sign-in.
- The first setup asks for these two choices, then shows only the steps they need.
- Halo reads the list of models from your server, so you no longer have to type the name.
- Providers replaces **Model**, **My server**, **Voice server** and **English is read by**. Halo can't change it by voice.

## 0.9.0

- New: **workflows**. Teach Halo a task once, give it a name, and next time just ask for it. Lead Halo through the steps and say “save this as a workflow”. Until you have your first one, Halo offers this itself when a task looks worth keeping.
- Halo can now also offer to remember something you mention. Nothing is saved without your yes.
- See, change, add and delete workflows under **Settings → Workflows**. They are Agent Skills, so you can paste a `SKILL.md` made for another agent. Halo can't run scripts.
- With **OpenAI voice**, Halo can use your workflows but not save new ones yet.

## 0.8.1

- **GPT-Live now says everything itself**, also the greeting and the questions on cards. The phone's own voice is no longer used with it, and you can interrupt a question too.
- Fixed: with GPT-Live, the greeting at the start was never said.
- Halo checks that GPT-Live really said the name and the message. If it put them in other words, such as when it sums up a long message, only a tap on the card counts.
- Fixed: Halo could freeze for a few seconds when it opened an app.

## 0.8.0

- New: while Halo runs, Android shows a **Halo chip in the status bar**, like it does for a recording. Tap it to **stop** or **mute** Halo. It needs Android 16 QPR1 or later.
- The small × at the edge is now off where the chip works. Turn it back on under **Settings**. A choice you already made stays.
- Halo asks once for permission to show notifications. Without it, Android hid Halo's notification, and the × stays.

## 0.7.1

- Fixed: with **My server** and **GPT-Live**, Halo stopped with “I can't use this screen” when an app took more than a second or two to open. It now waits up to 8 seconds for it.
- Fixed: with **GPT-Live**, a second voice could talk over Halo's question. While a question card is open, only Halo's own voice is heard.
- New: while Halo works on a request, the colors race around the edge of the screen until it's done, also while it thinks.

## 0.7.0

- New: **Halo asks on a card before critical buttons**, such as Send, Submit, Post, Pay, Book or Delete. Tap the card or, with **My server** or **GPT-Live**, answer aloud. Without an answer, or if the screen changes, Halo doesn't press it.
- Texts now always wait for your yes. With OpenAI voice, that is a tap on the card.
- When a long task pauses, you can also tap **Keep going** or **Stop here**.

## 0.6.2

- When a long task pauses, Halo now asks you to let it know whether to keep going. Answer in your own words. It also remembers the task for your answer.

## 0.6.1

- With **My server** and **GPT-Live**, Halo no longer gives up on a long task after 12 rounds. It now pauses after 40, and “go on” continues.
- When Halo can't use the open screen, such as some sign-in pages, it now says why.
- GPT-Live is now told to pass on every question about the screen instead of answering that it can't look.
- The log on your phone now names the kind of each action, and why a screen could not be used.

## 0.6.0

- New: **GPT-Live** under **Settings → Model**. It hears you while it talks, so you can interrupt Halo. It uses your ChatGPT plan, and your own server does the work on the screen. This is an experiment: OpenAI can block it at any time.
- With **My server**, “no” or “stop” right after your yes now cancels a call or text that Halo is still announcing.

## 0.5.4

- Fixed: scrolling threw the page almost three times too far. It now moves about as far as Halo's swipe.

## 0.5.3

- Fixed: **My server** always said “Your server didn't answer” with servers that stream by default, such as some model routers.
- When your voice server refuses the key, the model or the voice, Halo tells you once and uses the phone's voice for the rest of the session.
- Fixed: with **My server**, saying a phone number switched a Hebrew conversation to English.
- “Stop Halo” no longer waits for the result of a text that was just sent.
- “Bye” in answer to “Should I send it?” still doesn't send it, and now Halo says so.

## 0.5.2

- Fixed: after each sentence read by your voice server, Halo waited three extra seconds before it listened again.
- Fixed: a voice server that answers with an error page no longer plays as noise. The phone's voice reads the text instead.
- Fixed: with **My server**, a yes counts only with the name Halo read aloud, or its first word.
- Fixed: with **My server**, a call or text could start without a current picture of the screen.
- Fixed: a contact that Halo was still looking up could be called or texted after Halo said goodbye.
- Fixed: a tap at the very edge of the × could close Halo by itself.
- The log on your phone now keeps only words from a fixed list.

## 0.5.1

- With **My server**, “thanks, bye” right after you agree to a text no longer drops it. Halo sends it, tells you, and then closes. “Stop Halo” and “close” still cancel it, and Halo says so.
- When Halo closes after a goodbye, it finishes what it is saying first. If a call or text was still waiting, it says that it cancelled it.
- Halo can't mute or unmute the microphone itself. It can use its own app again while the microphone is muted.
- Choosing a voice during a session no longer plays a sample that Halo hears as your words.
- When your contacts can't be read, Halo says that instead of “I couldn't find Dana”.

## 0.5.0

- A more natural English voice: Halo can read English with your own speech server, such as Kokoro, under **Settings → Voice server**. The text it reads goes to that server. The phone's voice takes over when it can't be reached.
- Fixed: cancelling could miss a second call or text that Halo was still looking up.
- Fixed: a call or text could start from an answer whose picture was gone. Halo now needs a current picture for these.
- Fixed: with **My server**, “send it to Dina” could count as a yes for דנה.
- While you mute the microphone, Halo can't use its own app, so it can't unmute itself.
- A note that Halo remembers while **Memory** is open is no longer lost when you save.

## 0.4.9

- Close Halo with the small × at the right edge of the screen. Turn it off in Settings if you don't want it.
- Say “close” or “goodbye” to **My server** too.
- All settings are now on one page with large rows. It replaces the **•••** menu, and the credits moved there from Home.
- **My server** understands more ways to say yes and no, such as “yes, call Dana” and “no, call her”, and asks in the language you just spoke.
- Before it opens a WhatsApp chat, Halo asks “Did you mean Robert?” when the name isn't an exact match. This is also new with OpenAI voice since 0.4.3.
- Halo can change its settings on that page for you. Sign-in, reset, phone permissions, the default assistant and your server's details are locked during a session.

## 0.4.8

- Fixed: Halo got stuck when its own app was open, because it could not see or use that screen.
- **My server**: when Halo can't hear your answer to “Should I send it?”, it says so and doesn't send anything. A later “yes” can't send it either.
- Fixed: with **My server**, “correct it” counted as a yes, and “call *123#” could call 123 without asking.
- Looking for a contact no longer holds up the rest of Halo.

## 0.4.7

- When a name could mean several contacts, Halo names the closest ones first.
- **My server** understands more ways to say yes and no, such as “go for it”, “yes, text her” and “forget it”.
- **My server** keeps working in long conversations with servers that don't number their actions.

## 0.4.6

- **My server** reads every text and WhatsApp message back and sends it only after you say yes. It asks before calls too, except after a plain “call Dana”. The server can't change the call or text you said yes to.
- **My server** works without Skydive access. You still sign in with ChatGPT.
- Fixed: Halo could call a number you had just deleted or changed.
- A voice you chose on the phone also keeps online voices off when Halo falls back to English.

## 0.4.5

- Fixed: “call Dan” could choose Dina when the phone had found Daniel. Halo now asks which one, also with OpenAI voice.
- **My server** understands Hebrew names such as ג׳ון in a direct request.
- **••• → Voice** always lists English, which Halo falls back to.

## 0.4.4

- **My server** calls or texts right away only when you ask directly, such as “call Dana”. For anything else, Halo asks first.
- When you choose between two people Halo asked about, it contacts only that one.
- Cancelling a text also stops an answer that said it was sent.
- Fixed: a call from before you stopped Halo could still start in rare cases, and a tap could hit the wrong thing when Halo's settings opened at the same moment.
- A voice you chose on the phone keeps online voices off, also when that voice stops working.
- Finding a contact with a similar name is faster.

## 0.4.3

- Halo no longer takes “Dana” for “Dan” without asking when both are in your contacts.
- Fixed: a call or text from before you stopped Halo could still start afterwards.
- Cancelling a call or text also drops everything else from the same answer.
- **My server** calls or texts only someone you asked for, or after a clear yes. Before, ordinary words could count as a name.
- The same text to one person is sent once, even when the name was spelled in two ways.
- If you choose a voice on the phone, Halo no longer uses an online voice in that language.

## 0.4.2

- **My server** works with more servers and models, can do several things in one step, and says what went wrong when it can't continue.
- **My server** keeps going after a short speech recognition problem instead of ending the session.

## 0.4.1

- Halo finds the contact that sounds closest to what you said, also between Hebrew and English spelling. It asks when two are equally close.
- Halo talks more casually, and prefers an online voice when the phone has a good one. The voice's provider gets the text it reads.
- Fixed: Halo stayed silent when the screen changed, or could not be used, just as it was about to answer.
- Halo keeps a small log on the phone to help find why it was slow or stuck: times, states and error names, never what you say or see.
- Change the model in Halo's settings, or say “use my server” or “use OpenAI”.
- **My server** can now change Halo's settings, remember, forget and fill in WhatsApp messages.

## 0.4.0

- After you choose Halo as your assistant, it starts by itself and tells you what to say first. Setup shows an animation of the steps.
- New look: fine dots line the edge of the screen and pile up with your voice. The pointer is a ring of particles.
- Three pointers, all made of particles: Halo, Arrow and Comet.
- Halo has its own small settings panel for the pointer, glow and speaking speed. Say “open your settings”, or tap **••• → Settings**. You can also just say “make your pointer Comet”.
- Early test: use your own OpenAI-compatible server instead of OpenAI voice, under **••• → Model**. OpenAI voice stays the default.
- **••• → Reset Halo** runs setup again or erases everything. It replaces **Replay setup**.
- “Open phone settings” works in every phone language.
- Halo no longer has a built-in name. It greets you by name only after you save one under **••• → Memory**.

## 0.3.0

- Setup now has a **Make Halo your assistant** step that opens the right settings page. It is also in the **•••** menu until Halo is chosen.
- Setup explains Android's “Restricted setting” block step by step. **••• → Replay setup** shows it again.
- Halo uses the best voice on the phone for each language. Hear and choose voices under **••• → Voice**.
- Halo answers in the language you speak, if the phone has a voice for it. Its own lines are in English and Hebrew.
- Calls and texts wait until they were read aloud, then leave 2.5 seconds to cancel. If they can’t be read aloud, they don’t run.

## 0.2.0

- New name and look: Halo. A colorful glow around the screen shows when it connects, listens, speaks and works.
- Halo greets you by name and already knows the time, your battery, next alarm and calendar for the day.
- Say “remember” or “forget”. Edit everything under **••• → Memory**.
- Open apps, call and text without tapping through the screen. Calls and texts are read aloud first. Hold the power button to cancel.
- Hold the power button again to end a session.

## 0.1.27

- Install the same APK on 32-bit and 64-bit ARM phones running Android 13 or later.
- Pens and captions now use Skydive’s desktop color palette. Orange and pink no longer appear blue.

## 0.1.26

- Choose **••• → Mute microphone** while connecting or during a session. Screen sharing and control continue while muted.
- Show “Skydive usage limit reached” when the service reports a usage limit.
- Fix a disconnect that could happen when the video encoder delivered two frames in the same millisecond.

## 0.1.25

- Switch ChatGPT accounts or workspaces from the **•••** menu. Joyride now sends
  the selected workspace ID when starting a Skydive session, if available.

- Show an English Galaxy walkthrough only in the existing help video area after returning
  from Accessibility with the service off. Keep Joy and the app icons on the introduction
  and retry screens. Allow a direct return to Accessibility if no restriction warning appeared.
- Label debug builds **Joyride Dev** and their accessibility service **Joyride Controls (Dev)**.
- Match the Galaxy menu icons, adjacent rows and spacing to Android 13–17 examples.
  Scroll to Installed apps and center the animated highlight on each target.
