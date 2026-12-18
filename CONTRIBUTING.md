# Contributing to Glider

Thanks for helping. Glider operates people's phones, so the bar is: it must stay safe and private,
then fast, then clever. Read [ARCHITECTURE.md](ARCHITECTURE.md) for how it works, and the
[rules that must not be broken](CLAUDE.md#rules-that-must-not-be-broken) before you change
anything on the safety or privacy side.

## Getting set up

* JDK 17 or later (CI uses 21) and the Android SDK with platform 37 (`platforms;android-37.0`) and build tools 37.0.0.
* `./gradlew :core:test` runs the unit tests; `./gradlew :app:assembleDebug` builds a debug APK
  (on Windows, `gradlew.bat`).
* An Android 11+ phone or emulator. Install with `adb install -r app/build/outputs/apk/debug/app-debug.apk`,
  then turn on **Glider agent** in Accessibility settings.
* No API key is needed to work on most things: choose **Demo** as the model and run the offline
  checks below.

## Checking your change

1. `./gradlew :core:test` passes. Every behavior change in `core/` comes with a unit test; tests
   use fakes and never the network.
2. `./gradlew :app:assembleDebug` builds without new warnings.
3. On a device or emulator, with **Demo** as the model, type these tasks in Glider:
   * `selftest`: open, element tap, typing, back, a confirmation sheet, the done check;
   * `selftest realistic`: the same with model-like delays, for anything timing-related;
   * `selftest question`: Glider asks a question; answer it by voice or by typing.
4. For anything visual, check a small phone, a tablet, landscape and large text. With adb:
   `adb shell wm size 720x1280`, `adb shell wm density 320`,
   `adb shell settings put system font_scale 1.3`, and `wm size reset` / `wm density reset` after.
5. Key shortcuts cannot be tested with `adb shell input keyevent` (those keys skip the
   accessibility key filter); see [ARCHITECTURE.md › Testing](ARCHITECTURE.md#testing).

Say in the pull request what you could not check, for example real model calls.

## Safety changes

Changes to `SafetyGate`, `TaskScope`, `ContentFilter`, the planner's `act` or `ask`, judges,
`ProviderFactory` or settings need a test that shows the safe behavior still holds, not only that
the new behavior works. Some things are never accepted: a path around the safety gate, a setting
that lifts a refusal, letting text on screen widen what the user asked for, sending screen data
somewhere new without a consent switch, and telemetry of any kind.

## Style

Kotlin with 4-space indents and trailing commas (`kotlin.code.style=official`). No vendor SDKs for
model providers: thin HTTP clients over OkHttp and `kotlinx.serialization`'s `JsonElement`.
User-facing text is plain, specific and short, and buttons are named for what they do.
Keep [README.md](README.md) and [ARCHITECTURE.md](ARCHITECTURE.md) true when behavior changes.

## Licensing

Glider is Apache 2.0. By contributing you agree that your contribution is licensed under the same
terms. Third-party code or assets need a compatible license and a line in [NOTICE](NOTICE).

If you use an AI coding assistant, [CLAUDE.md](CLAUDE.md) is written for it.
