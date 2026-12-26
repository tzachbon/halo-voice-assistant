# Assistant checks

`pkg` is `dev.tzach.joyride`, or `dev.tzach.joyride.debug` for a debug build.

| ID | Claim | Check |
|---|---|---|
| AC1 | Android accepts the app as the assistant | `adb shell cmd role add-role-holder android.app.role.ASSISTANT $pkg`, then `adb shell cmd role get-role-holders android.app.role.ASSISTANT` prints `$pkg` and `adb shell settings get secure voice_interaction_service` ends in `.AssistantService` |
| AC2 | No screen sharing prompt | Start from the assistant, tile and widget. `adb shell dumpsys activity activities \| grep -c MediaProjectionPermission` prints 0 each time |
| AC3 | Without screenshots, Halo says what to do instead of starting | Turn off screenshots for Halo Controls and tap Start |
| AC11 | A locked phone cannot start a session from the assistant, and neither can another app through Android's public calls. Android's hidden `launchAssist` probably can, and the session is then visible | `AssistantTest` |
| AC4 | With a self-hosted voice, replies are read aloud and the microphone pauses meanwhile | `LabelSpeechTest`, `SessionMicrophoneTest` |
| AC22 | With ChatGPT's voice, the user can interrupt Halo while it talks | `LiveTurnsTest`, `ConversationTest` |
| AC5 | "Open the Clock app and tell me the time" works | Clock is in front within 30 seconds and the time is spoken, three times out of three |
| AC7 | Reboot | `adb reboot`, unlock, start from the assistant. AC2 still prints 0 |
| AC8 | Updates install in place | `adb install -r` of a second build with the same key succeeds and sign-in is kept |
| AC9 | The phone | Long-press power on the unlocked phone and repeat AC5 by voice |
| AC12 | A call waits until it was read aloud. A text waits for a yes, and then for the voice to end. Both can be cancelled, and never run twice | `SpokenActionsTest`, `SpeechSafetyTest` |
| AC13 | A person or memory is never guessed when more than one fits. For an app, Halo opens the closest name and says which | `HaloTest` |
| AC24 | Halo saves a memory at once only when all of it is in the user's own request, asks before it saves another one or deletes one, and can't use its own memory page during a session | `ConsentTest`, `ConversationTest`, `SetupTest` |
| AC14 | The model learns the user's memory and briefing | `HaloTest` |
| AC15 | The dots, pointers, greeting and new screens look right | `AuraTest`, and a look at the pictures that `PictureTest` saves |
| AC16 | Each reply uses a voice in its own language, falls back to one on the phone, and always reopens the microphone | `VoicesTest`, `LabelSpeechTest` |
| AC17 | Setup offers the assistant step once, and the access steps are in order | `SetupTest` |
| AC18 | Choosing the assistant starts the first session, and the settings panel works over another app | `FirstSessionTest`, run by itself on a test device |
| AC19 | A setting changed by voice or by touch applies at once. | `LookTest`, `HaloTest` |
| AC21 | Every combination of providers asks only for what it needs, and a new choice counts only once it is complete | `ChoiceTest`, `SetupTest`, `ConversationTest`, `PlanChatTest` |
| AC34 | With the voice on the phone, only files with the right checksum are loaded, no online voice reads, and the only spoken Hebrew yes is a plain "כן" | `PhoneVoiceTest`, `PhoneEarsTest`, `ConversationTest` |
| AC20 | Halo can close by voice and by touch, never presses its own close button, and cannot use the settings that are only for the user | `ConsentTest`, `FirstSessionTest`, `SetupTest` |
| AC23 | Halo never presses a button that posts, pays, deletes, orders, books, approves or installs. It presses one that sends a text only in the apps chosen for that and after a yes to that text on that page, and leaves it to the user where it sees an amount of money. Only a WhatsApp message that the user already said yes to can have an amount in it | `CriticalTest`, `ConversationTest` |
| AC25 | Only a whole request to open an app, go home or go back runs without the model, once, and never while Halo works or right after it asked something with a question mark. A whole request to open or return to Google Maps also interrupts work (AC37), but not when it can answer such a question. What the user taught Halo comes first | `InstantTest`, `HaloTest`, `LiveTurnsTest`, `ConversationTest` |
| AC26 | A task keeps all of its parts, what the user added and what Halo kept until it is done, stopped or replaced. A sentence starts it once. A stop, or a no to what Halo asked about it, ends it, by voice, touch or power button. So does a plain no while Halo works, unless it can answer a question. What Halo reads leaves out password fields and protected pages, needs Android 14, and is never logged. Halo tries to leave out hidden text | `ErrandTest`, `AskingTest`, `LiveTurnsTest`, `ServerChatTest`, `ConversationTest` |
| AC28 | A long task has a list of its parts. A part counts as done only after an action that ran and a new picture or text of the page that confirms it, or once Android took the text. A text or press that went out stays on record until the task ends. Before a task with a list or a correction ends, the model sees once what its last action did. A question about the progress changes no task, card, call or text. ChatGPT's voice gets only the user's own words, numbers and states, and hears when a task ends or is stopped, never that it worked. A new request begins only after everything before it has cleaned up | `ErrandTest`, `StatusTest`, `LiveTurnsTest`, `WorkerTest`, `ConversationTest` |
| AC27 | A refused button that is only in the way never ends a task. Halo stays quiet until two other ways were really tried or the limit is reached, and then says it once. A button that the user asked for or can mean, or that costs money, is handed over at once and no second way is tried. It can be meant when the request has a word outside of a message that Halo doesn't know | `ObstacleTest`, `ConversationTest` |
| AC29 | A session from the watch leaves the screen of a locked phone alone. Each call and text waits for a yes there, and for every word that the watch heard before | `WristTest`, `BarrierTest`, `SpokenActionsTest` |
| AC30 | A watch without a PIN learns nothing personal and can't make Halo act. While the link is off, Android has nothing it could start for a watch | `WristTest` |
| AC31 | A watch accepts Halo as its assistant and opens it with the button, and refuses the watch app over Halo's phone app | `android/scripts/watch-check.sh` on a virtual watch |
| AC32 | The watch app can't take Halo's place on a phone | `ReleaseTest` |
| AC33 | Only going home, opening an app and highlighting start while the rest of the answer is still being written. Each runs once, and never after a stop or a newer request | `ServerChatTest`, `PlanChatTest`, `ConversationTest` |
| AC35 | The side that answers questions gets no picture, and hands over only the user's own words. It alone can search the web, and only with ChatGPT. A question about the progress answers no card, cancels nothing and ends no task, and the side that answers learns of a task only its state and the user's own words. Once something from outside was read, also the exact text of a page on the screen, the calendar or an old talk, no call goes out and no memory is saved without a yes | `TalkTest`, `PlanChatTest`, `SaidTest`, `StatusTest`, `ConversationTest` |
| AC36 | A session in which the user said something is kept as text on the phone, and a later session can go on with it, only as it was really spoken, and nothing of it is written again after it was deleted. An old talk is found by its words or day, never the one that is running. The log has no word of a talk. The user can read, delete and turn off talks, and Halo can't. Logging out of Halo or deleting the user deletes them all | `TalksTest`, `TalkTest`, `ConversationTest`, `SetupTest`, `HaloUserDeviceTest` |
| AC37 | With ChatGPT's voice, a second request waits for the first one, and a third is refused aloud. A correction changes the one it is about, and what it replaced never acts again. A stop, or a plain no while Halo works, ends both, and what is still being sorted. The two never share kept text, refused buttons, words, a yes or a lock. "Open Maps" ends the one that runs, and only after Halo knows that no note, workflow or question is about it. That task keeps all of its memory and never goes on by itself | `JobTest`, `SorterTest`, `DetourTest`, `ConversationTest` |

## Android facts

- [`takeScreenshot`](https://developer.android.com/reference/android/accessibilityservice/AccessibilityService#takeScreenshot(int,%20java.util.concurrent.Executor,%20android.accessibilityservice.AccessibilityService.TakeScreenshotCallback)) exists from API 30 and needs `canTakeScreenshot`.
- Requests less than 333 ms apart fail: `ACCESSIBILITY_TAKE_SCREENSHOT_REQUEST_INTERVAL_TIMES_MS` in [AccessibilityService.java](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/core/java/android/accessibilityservice/AccessibilityService.java). Halo takes one picture per step, and tries again when it comes too early.
