# Contributing

Halo is a small experiment. Bug reports and focused pull requests are welcome, from people and from coding agents. Look at the [open issues](https://github.com/tzachbon/halo-voice-assistant/issues) for ideas. For anything large, open an issue first.

You need no ChatGPT account, server, signing key or phone to build Halo and run its tests.

## Set up

Use JDK 21, Android SDK 37, and Build Tools 37.0.0 or 36.0.0. Set `JAVA_HOME` and `ANDROID_HOME`. The Gradle wrapper brings its own Gradle.

```sh
git clone https://github.com/tzachbon/halo-voice-assistant.git
cd halo-voice-assistant/android
./gradlew assembleDebug
```

Install `android/app/build/outputs/apk/debug/app-debug.apk`. Look for **Halo Dev** and **Halo Controls (Dev)**. The debug app has its own sign-in and can sit next to a release install.

The Halo user (login and sync) needs a Firebase project of your own. Set `HALO_FIREBASE_PROJECT`, `HALO_FIREBASE_APP`, `HALO_FIREBASE_KEY` and `HALO_GOOGLE_CLIENT` before you build. Without them, Halo works and leaves the login out.

## Check your change

Run every `./gradlew` command in `android/`. CI runs these on every pull request:

```sh
./gradlew testDebugUnitTest lintRelease assembleDebug assembleDebugAndroidTest
```

If you changed `firestore.rules` or the sync, also run `npm ci && npm test && npm run sync` in `functions/`. CI does. It needs Node 22 or later and starts Firebase's emulator, never a real project.

One test class: `./gradlew testDebugUnitTest --tests '*CriticalTest'`.

If you changed a session, a screen, the overlay or the glow, also run the device tests. Use an emulator with Android 13 or later and a Google APIs image, never your own phone: the tests turn Halo Controls on and change settings. They replace the microphone, voice, server, calls and texts, so nobody is contacted.

```sh
# Set ANDROID_SERIAL first
./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=inc.fun.joyride.SetupTest
# All of them
./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.notClass=inc.fun.joyride.FirstSessionTest,inc.fun.joyride.VoiceServerTest
```

The tests need the screen of a phone, such as 720 x 1600 at 280 dpi. `VoiceServerTest` needs a real voice server. `FirstSessionTest` makes Halo Dev the assistant and leaves it so. Run it by itself, with `class`. No emulator? Say so in the pull request. A maintainer can add the `device tests` label, and GitHub runs them once for that commit.

[docs/assistant-checks.md](docs/assistant-checks.md) lists what the assistant must do and how to check it.

## Find your way

| Path | Contents |
|---|---|
| `android/app/` | Screens, sign-in, memory, phone actions, and the unit and device tests |
| `android/kernel/service/` | The live session: capture, microphone, speech, overlay and gestures. It is compiled into `android/app/` |
| `android/kernel/link/` | What the phone and the watch app share: their messages, and the call with ChatGPT's voice |
| `android/wear/` | The watch app. It has the same app ID as Halo on the phone, so never install it on a phone |
| `docs/` | The website (`index.html`) and developer notes |

In `android/kernel/service/src/inc/fun/joyride/skydive/`:

| File | What it decides |
|---|---|
| `SkydiveForeground.kt` | The session itself: starting, stopping, taps, questions and handing the last tap over |
| `ServerModel.kt`, `ServerChat.kt`, `PlanChat.kt` | Vision and intelligence: one request with a picture, then its actions |
| `PhoneEars.kt`, and `PhoneVoice.kt` in `android/app/` | The voice on the phone: the microphone, the models and their download |
| `LiveCall.kt`, `LiveTurns.kt` | ChatGPT's voice, and whose words count as an answer |
| `Talk.kt` | The side that answers questions. It gets no picture and can't touch the phone |
| `Sorter.kt` | With ChatGPT's voice: which finished sentence is work for Halo, and what happens when nobody can tell |
| `Job.kt` | What was true when the user began to speak. A yes and a stop count for that |
| `Critical.kt` | Which buttons are left to the user |
| `SkydiveWindows.kt` | Reading the screen through Accessibility |
| `ScreenReader.kt`, `ScreenList.kt` | The numbered list of buttons and fields that goes with each picture |
| `Steps.kt` | Several steps of one answer, each checked again right before its touch |
| `SpokenActions.kt`, `Confirmation.kt` | One line at a time, and long answers in pieces. Calls and texts: read aloud, ask, wait, run once |
| `Said.kt` | What was said in this session, only in memory |

The code still uses Joyride's names, such as the `inc.fun.joyride` package. Please don't rename them.

## Pull requests

- Branch from `main` and open the pull request against `main`. Change one thing at a time and say how you tested it.
- Add a test when you change behavior.
- Halo must never send, pay, call or delete without the user. If you touch `Critical.kt`, `LiveTurns.kt`, `Confirmation.kt` or `SpokenActions.kt`, never loosen a check without an issue about it first.
- Don't raise the version or add release notes. The maintainer does that for each release.
- If you change what Halo shares or which permissions it uses, update the README, `docs/index.html` and the notice in `strings.xml` too.
- Keep personal details out of tests, logs and screenshots.

Contributions are under the [MIT License](LICENSE).

## Release (maintainer)

1. Bump `versionCode` and `versionName` in `android/app/build.gradle.kts`. Give the watch app in `android/wear/build.gradle.kts` the same `versionName`, and its own `versionCode` plus one. `ReleaseTest` says which notes are missing.
2. Point `SKYDROID_KEY_DIR` at the folder with `release.p12` and its `password` file, then run `./android/scripts/release.sh`. It tests, signs and verifies.
   A release with the login needs the newest `firestore.rules` in the Firebase project first. With older ones, nobody can delete their Halo user, and a phone that tries stops syncing. Publish them, compare them in the Firebase console, and set `HALO_RULES_PUBLISHED` to the first 12 characters of `sha256sum firestore.rules`. The script stops when that doesn't match. Also replace every test build with the login that is older than this rule file: it takes a deleted user for an empty one and clears the memory on that phone. For the same reason, never go back to older rules or an older app with the login once someone was deleted: older rules let a deleted user come back.
   It stops when one of the four `HALO_` values is missing, because the app would come out without its login and nobody would notice. To leave the login out on purpose, set `HALO_WITHOUT_LOGIN=1`. Halo then works as before and syncs nothing. That is for a release before the signed app is registered in the Firebase project: until then, logging in with Google can't work, and a new install would ask for it.
3. Create a GitHub release with the tag `v<version>`. Attach `halo-<version>.apk`, `halo-watch-<version>.wear.zip` and their `.sha256` files from `android/app/build/outputs/apk/release/`. Never attach the watch app as an APK, because Obtainium could then install it on a phone in place of Halo.

Never commit the key, and keep a backup of it. Without it, updates can't install over the current app.
