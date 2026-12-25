# Assistant checks

`pkg` is `dev.tzach.joyride`, or `dev.tzach.joyride.debug` for a debug build.

| ID | Claim | Check |
|---|---|---|
| AC1 | Android accepts the app as the assistant | `adb shell cmd role add-role-holder android.app.role.ASSISTANT $pkg`, then `adb shell cmd role get-role-holders android.app.role.ASSISTANT` prints `$pkg` and `adb shell settings get secure voice_interaction_service` ends in `.AssistantService` |
| AC2 | No screen sharing prompt | Start from the assistant, tile and widget. `adb shell dumpsys activity activities \| grep -c MediaProjectionPermission` prints 0 each time |
| AC3 | Without screenshots, Halo says what to do instead of starting | Turn off screenshots for Halo Controls and tap Start |
| AC11 | A locked phone cannot start a session from the assistant, and neither can another app through Android's public calls. Android's hidden `launchAssist` probably can, and the session is then visible | `AssistantTest` |
| AC4 | With a self-hosted voice, replies are read aloud and the microphone pauses meanwhile | `LabelSpeechTest`, `SessionMicrophoneTest` |
| AC22 | With ChatGPT's voice, the user can interrupt Halo while it talks. A long answer then goes on only after words such as "go on" | `LiveTurnsTest`, `SpokenActionsTest`, `ConversationTest` |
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
| AC20 | Halo can close by voice and by touch, never presses its own close button, and cannot use the settings that are only for the user | `ConsentTest`, `FirstSessionTest`, `SetupTest` |
| AC23 | Halo never presses a button that posts, pays, deletes, orders, books, approves or installs. It presses one that sends a text only in the apps chosen for that and after a yes to that text on that page, and leaves it to the user where it sees an amount of money | `CriticalTest`, `ConversationTest` |
| AC25 | Only a whole request to open an app, go home or go back runs without the model, once, and never while Halo works or right after it asked something with a question mark. What the user taught Halo comes first | `InstantTest`, `LiveTurnsTest`, `ConversationTest` |
| AC26 | A task keeps all of its parts, what the user added and what Halo kept until it is done, stopped or replaced. A sentence starts it once. A stop, or a no to what Halo asked about it, ends it, by voice, touch or power button. So does a plain no while Halo works, unless it can answer a question. What Halo reads leaves out password fields and protected pages, needs Android 14, and is never logged. Halo tries to leave out hidden text | `ErrandTest`, `AskingTest`, `LiveTurnsTest`, `ServerChatTest`, `ConversationTest` |
| AC27 | A refused button that is only in the way never ends a task. Halo stays quiet until two other ways were really tried or the limit is reached, and then says it once. A button that the user asked for, or that costs money, is handed over at once and no second way is tried | `ObstacleTest`, `ConversationTest` |
| AC28 | The side that answers questions gets no picture, and hands over only the user's own words. It alone can search the web, and only with ChatGPT. Once something from outside was read, also the exact text of a page on the screen or an old talk, no call goes out and no memory is saved without a yes | `TalkTest`, `PlanChatTest`, `SaidTest`, `ConversationTest` |
| AC29 | A session that was a talk is kept as text on the phone, only as it was really spoken, and nothing of it is written again after it was deleted. An old talk is found by its words or day, never the one that is running. The log has no word of a talk. The user can read, delete and turn off talks, and Halo can't | `TalksTest`, `TalkTest`, `ConversationTest`, `SetupTest` |
| AC30 | With ChatGPT's voice, a second request waits for the first one, and a third is refused aloud. A correction changes the one it is about, and what it replaced never acts again. A stop ends both. The two never share kept text, refused buttons, words or a yes | `JobTest`, `SorterTest`, `ConversationTest` |
| AC31 | A talk ends after 10 quiet minutes, after 2 on a locked phone, and after 2 hours. With ChatGPT's voice and the switch on it goes on behind the lock, where nothing is touched, called, sent, saved or looked up, nothing from before the lock happens, and no request there has Halo's memory, calendar, old talks or anything that Halo said before the lock. The side that uses the phone never learns what a locked phone heard. The old voice may finish its sentence for up to 10 seconds, then the new one has 10, so without it the talk ends after up to about 20. There, the power button only ends a talk, and the microphone can only be turned off | `LockTest`, `HandoverTest`, `AssistantTest`, `TalkLimitTest`, `QuietTest`, `ConversationTest` |

## Android facts

- [`takeScreenshot`](https://developer.android.com/reference/android/accessibilityservice/AccessibilityService#takeScreenshot(int,%20java.util.concurrent.Executor,%20android.accessibilityservice.AccessibilityService.TakeScreenshotCallback)) exists from API 30 and needs `canTakeScreenshot`.
- Requests less than 333 ms apart fail: `ACCESSIBILITY_TAKE_SCREENSHOT_REQUEST_INTERVAL_TIMES_MS` in [AccessibilityService.java](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/core/java/android/accessibilityservice/AccessibilityService.java). Halo takes one picture per step, and tries again when it comes too early.
