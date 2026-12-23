# Assistant checks

`pkg` is `dev.tzach.joyride`, or `dev.tzach.joyride.debug` for a debug build.

| ID | Claim | Check |
|---|---|---|
| AC1 | Android accepts the app as the assistant | `adb shell cmd role add-role-holder android.app.role.ASSISTANT $pkg`, then `adb shell cmd role get-role-holders android.app.role.ASSISTANT` prints `$pkg` and `adb shell settings get secure voice_interaction_service` ends in `.AssistantService` |
| AC2 | No screen sharing prompt | Start from the assistant, tile and widget. `adb shell dumpsys activity activities \| grep -c MediaProjectionPermission` prints 0 each time |
| AC3 | The prompt is used only when screenshots are unavailable | `CaptureTierTest` |
| AC11 | Another app or a locked phone cannot start a session from the assistant | `AssistantTest` |
| AC4 | Replies are read aloud and the microphone pauses meanwhile | `LabelSpeechTest`, `SessionMicrophoneTest` |
| AC5 | "Open the Clock app and tell me the time" works | Clock is in front within 30 seconds and the time is spoken, three times out of three |
| AC6 | Fallback | With OpenAI voice and screenshots unavailable, one prompt appears and a session starts. When they start failing during a session, it ends, then one prompt appears. If the microphone was muted, it only ends |
| AC7 | Reboot | `adb reboot`, unlock, start from the assistant. AC2 still prints 0 |
| AC8 | Updates install in place | `adb install -r` of a second build with the same key succeeds and sign-in is kept |
| AC9 | The phone | Long-press power on the unlocked phone and repeat AC5 by voice |
| AC12 | Calls and texts wait until read aloud, can be cancelled, and never run twice | `SpokenActionsTest`, `SpeechSafetyTest` |
| AC13 | A person, app or memory is never guessed when more than one fits | `HaloTest` |
| AC14 | Skydive learns the user's memory and briefing, and only commands the phone understands | `ProtocolTest`, `HaloTest` |
| AC15 | The dots, pointers, greeting and new screens look right | `AuraTest`, and a look at the pictures that `PictureTest` saves |
| AC16 | Each reply uses a voice in its own language, falls back to one on the phone, and always reopens the microphone | `VoicesTest`, `LabelSpeechTest` |
| AC17 | Setup offers the assistant step once, and the access steps are in order | `SetupTest` |
| AC18 | Choosing the assistant starts the first session, and the settings panel works over another app | `FirstSessionTest`, run by itself on a test device |
| AC19 | A setting changed by voice or by touch applies at once. A new model answers from the next session | `LookTest`, `HaloTest`, `ProtocolTest` |
| AC20 | Halo can close by voice and by touch, never presses its own close button, and cannot use the settings that are only for the user | `ConsentTest`, `FirstSessionTest`, `SetupTest` |
| AC10 | Upstream checks | `./gradlew testDebugUnitTest lintRelease && node --test tests/*.test.mjs` |

## Android facts

- [`takeScreenshot`](https://developer.android.com/reference/android/accessibilityservice/AccessibilityService#takeScreenshot(int,%20java.util.concurrent.Executor,%20android.accessibilityservice.AccessibilityService.TakeScreenshotCallback)) exists from API 30 and needs `canTakeScreenshot`.
- Requests less than 333 ms apart fail: `ACCESSIBILITY_TAKE_SCREENSHOT_REQUEST_INTERVAL_TIMES_MS` in [AccessibilityService.java](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/core/java/android/accessibilityservice/AccessibilityService.java). Skydive therefore sees about 3 pictures a second.
