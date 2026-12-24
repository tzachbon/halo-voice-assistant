# For coding agents

Read [CONTRIBUTING.md](CONTRIBUTING.md) first. It has the setup, the checks, the code map and the pull request rules. [docs/assistant-checks.md](docs/assistant-checks.md) lists what must stay true.

- Before you say a change is done, run `./gradlew testDebugUnitTest lintRelease assembleDebug assembleDebugAndroidTest` in `android/`.
- For `ios/`, read [ios/README.md](ios/README.md) and [ios/Docs/Development.md](ios/Docs/Development.md), and run `make test` in `ios/`. Never commit an Apple team ID, device identifier, pairing record or signing file.
- Never run device tests, or anything else through `adb`, on a real phone unless its owner asks for it.
- Halo sees the screen and can call and text. Never weaken a question, a check or the list of buttons left to the user to make a test pass.
- Never put real names, phone numbers, server addresses, keys or sign-in data in code, tests, logs, screenshots or commit messages. The tests use invented people such as Dana.
- Keep changes small and plain. Prefer the platform and what is already here to a new dependency.
- Unless the maintainer asks for a release, don't raise the version or publish one. Never rename Joyride's packages or change `applicationId`.
