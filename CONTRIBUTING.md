# Contributing

Halo is a small experiment. Bug reports and focused pull requests are welcome. For anything large, open an issue first.

## Set up

Use JDK 21, Android SDK 37, Build Tools 37.0.0 or 36.0.0, and Node 24 or later. Set `JAVA_HOME` and `ANDROID_HOME`.

```sh
./gradlew assembleDebug
```

Install `app/build/outputs/apk/debug/app-debug.apk`. Look for **Halo Dev** and **Halo Controls (Dev)**. The debug app has its own sign-in and can sit next to a release install.

## Check your change

CI runs these on every pull request:

```sh
./gradlew testDebugUnitTest lintRelease assembleDebug
node --test tests/*.test.mjs
```

If you changed a screen, the overlay or the glow, also run the device tests on an emulator. They need no ChatGPT account.

```sh
# Set ANDROID_SERIAL first
./gradlew connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.notClass=inc.fun.joyride.FirstSessionTest
```

`FirstSessionTest` makes Halo Dev the assistant and leaves it so. Run it by itself, on a test device, with `class` instead of `notClass`.

[docs/assistant-checks.md](docs/assistant-checks.md) lists what the assistant must do and how to check it. The [video benchmark](docs/benchmark.md) runs on a phone.

## Find your way

| Path | Contents |
|---|---|
| `app/` | Screens, sign-in, memory, phone actions, and the unit and device tests |
| `kernel/service/` | The live session: capture, microphone, speech, overlay and gestures |
| `kernel/runtime/` | JavaScript that turns Skydive's commands into phone actions |
| `tests/` | Node tests for `kernel/runtime/` |
| `docs/` | The website (`index.html`) and developer notes |

The code still uses Joyride's names, such as the `inc.fun.joyride` package. Please don't rename them. The app ID `dev.tzach.joyride` can never change, because updates would stop installing.

## Pull requests

- Change one thing at a time and say how you tested it.
- Add a test when you change behavior.
- If you change what Halo shares or which permissions it uses, update the README, `docs/index.html` and the notice in `strings.xml` too.
- Keep personal details out of tests, logs and screenshots.

Contributions are under the [MIT License](LICENSE).

## Release (maintainer)

1. Bump `versionCode` and `versionName` in `app/build.gradle.kts`.
2. Add the changes to `CHANGELOG.md` and to `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`.
3. Point `SKYDROID_KEY_DIR` at the folder with `release.p12` and its `password` file, then run `./scripts/release.sh`. It tests, signs and verifies.
4. Create a GitHub release with the tag `v<version>`. Attach `halo-<version>.apk` and `halo-<version>.apk.sha256` from `app/build/outputs/apk/release/`.

Never commit the key, and keep a backup of it. Without it, updates can't install over the current app.
