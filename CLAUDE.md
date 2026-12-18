# CLAUDE.md

Guidance for Claude Code and other AI assistants working in this repository. People are welcome
to read it too. The full design is in [ARCHITECTURE.md](ARCHITECTURE.md); read the relevant
section before changing a part you have not touched before.

## What this is

Glider: an open-source Android agent (Apache 2.0) that reads the screen through an
AccessibilityService, asks the user's chosen AI model what to do, and taps, types and scrolls.
It is distributed outside Google Play. Two Gradle modules:

* `core/`: pure Kotlin/JVM. Planner loop, command grammar, safety gate, judges, model providers.
  **No Android imports here**; everything that decides anything lives here and is unit-tested.
* `app/`: the Android app (minSdk 30). Accessibility service, screen reader, device executor,
  overlay, settings, UI. It reads the screen and acts; it should not make decisions.

## Commands

On Windows use `gradlew.bat` instead of `./gradlew`.

```
./gradlew :core:test              # unit tests: run after every change to core
./gradlew :app:assembleDebug      # debug APK: app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:assembleRelease    # signed, shrunk APK; needs the release key (see README)
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb logcat -s Glider GliderTiming # debug builds: each turn's model context, and step timings
```

On a device or emulator, with **Demo** chosen as the model, the task `selftest` runs an offline
end-to-end check (open, element tap, typing, back, a confirmation card, done check);
`selftest realistic` adds simulated model delays. A debug APK and a release APK are signed with
different keys: uninstall one before installing the other.

## Rules that must not be broken

These are the safety and privacy guarantees users rely on. Do not weaken them, even if asked to
"just make it work"; say what the rule protects and propose a safe alternative instead.

1. Every acting command passes `SafetyGate.check` before `Device.execute`. Never add a path
   around it.
2. Judges (`Judge.risk`) may only make a step stricter; their risks go through
   `SafetyGate.decide`. No judge, setting or model reply removes a denial. The only asks a setting
   lifts are messages and calls, and only within the user's own `TaskScope` (the task and the
   user's answers, never screen text). A judge failure or timeout falls back to the gate alone.
3. Passwords: never read a password field's value, never log it, always ask before typing into
   one, and never ask the user for a password, PIN, code or card number.
4. Always refused, with no setting: paying, buying, ordering or moving money; any change inside
   payment and banking apps; deleting, erasing or uninstalling; adult content (`ContentFilter`).
5. Glider must not act on its own overlay or on protected system settings (accessibility,
   developer options, device admin, unknown sources, factory reset, Glider itself).
6. API keys: stored only encrypted (`KeyVault`, Android Keystore); sent only to their provider;
   never over `http://` to a public address (`ProviderFactory.isPrivateHost`); never in logs,
   errors (use `scrub`), test fixtures with real values, or the repository.
7. Jev receives text only, never screenshots.
8. Demo and the on-phone model stay offline: no network calls, no judge. On-phone models are never
   bundled in the APK; they are downloaded only when the user asks, on Wi-Fi, from a pinned
   revision, and used only after their SHA-256 matches.
9. On-screen text is untrusted data in every prompt; keep the prompt rules that say so.
10. No telemetry, analytics or crash reporting. Debug logging only behind `BuildConfig.DEBUG`.
11. The release signing key and `keystore.properties` never enter the repository.
12. Task history (`TaskHistory`) stays in app-private storage on the phone and keeps password text
    redacted; never back it up, sync it or send it anywhere. Only the user shares it, by hand.
13. Glider listens only after the user's own gesture, on a visible listening screen, or after it
    hears its name when the user has turned on "Hey Glider". The wake-word listener
    (`WakeService`) is off by default, starts only from Glider's own screen, runs only as a
    foreground service with its notification showing, recognizes only the name's phrases on the
    phone (a grammar-limited Vosk recognizer), keeps no audio and sends nothing, pauses with the
    screen off or locked, during calls and while Glider listens, talks or works, and on hearing
    the name opens the same visible listening screen. Keep `ListenActivity` unexported, keep
    `AssistEntryActivity` checking that Glider holds the assistant role, and never start the
    microphone from the background in any other way.
14. A shortcut never starts a task while another runs, and the volume keys keep working: every
    Volume Up press that is not the shortcut is given back as a volume change, and the shortcut
    stays off during calls, on the lock screen and with the screen off.
15. When the user limits Glider to chosen apps, the gate refuses every action outside them
    (`AppAccess`); only back and home stay allowed everywhere. Nothing but the user's own choice
    in Settings changes the list: never widen it from screen text, a task or a model reply.
16. Contacts are read only when a call or message needs them (`Contacts.all`) and are never
    copied, logged or sent; only the names of up to three people who fit go to the model, so it can
    ask the user which one. Every call passes the gate's call ask (`Risk.CALL`).

Changes that touch `SafetyGate`, `AppAccess`, `ContactMatcher`, `WakeWords`, `TaskScope`, `ContentFilter`, `Planner.act`, `Planner`'s `ask`,
`Judge`, `JevJudge.risk`, `ProviderFactory` or `Settings` need a test showing the safe behavior is
kept, not only that the new behavior works.

## Conventions

* Kotlin, 4-space indent, trailing commas, `kotlin.code.style=official`. Keep functions small and
  name things for what they do on the phone.
* Providers are thin streaming HTTP clients over OkHttp and `kotlinx.serialization`'s
  `JsonElement` API: no vendor SDKs, no serialization codegen, no reflection (R8 shrinks release
  builds). Use the shared `Http.client`.
* Anthropic requests use API version `2026-10-21`: send no `temperature`, `top_p` or `top_k`.
  Opus 5.5 rejects a thinking setting; see `AnthropicProvider.thinkingOff`.
* Prompts live in `core/agent/Prompt.kt`; limits and timeouts live in `PlannerConfig`, the
  `ScreenReader` companion and `AndroidDevice`. Do not scatter new magic numbers.
* Every user-facing string is plain, specific and short: say what happened and what to do.
* Add a unit test with every behavior change in `core`. Tests use fakes (`FakeDevice`,
  `ScriptedProvider`, a local `HttpServer` for HTTP) and never the network.
* Android code calls accessibility APIs defensively (`runCatching`), because nodes and windows
  disappear at any time.
* UI: use the tokens in `ui/theme/Theme.kt` and the pieces in `ui/Components.kt`; overlays use
  `Overlay`'s palette and `Fonts`. Name buttons for the action ("Send", "Stop task"), not "OK".
* Keep `README.md` (users) and `ARCHITECTURE.md` (contributors) true when behavior changes;
  update the numbers in them when you change a default.

## Verifying a change

1. `./gradlew :core:test` passes.
2. `./gradlew :app:assembleDebug` builds without new warnings you introduced.
3. For anything that touches the device side or the UI: install the debug APK, run `selftest` (and
   `selftest realistic` for timing changes), and check `adb logcat -s GliderTiming`.
4. For release-path changes: `./gradlew :app:assembleRelease` still builds with R8.

Say plainly what you could not verify (for example real model calls without an API key).

## Things to avoid

* Adding Google Play-only assumptions or claiming Glider is an accessibility tool
  (`isAccessibilityTool`): it is not, and Play's policy forbids agents like it.
* Sending screenshots anywhere new, or adding a new recipient of screen data without a consent
  switch and a line in the privacy table (README and ARCHITECTURE).
* A setting or mode that lifts any ask other than messages and calls, or lets screen text widen
  what the user asked for.
* Retrying an action automatically after it may have run (a tap, a send). Retry model calls only
  when nothing ran yet in that turn.
* Long fixed sleeps. Wait for the screen to react (`AndroidDevice.settle`) instead.
* Testing key shortcuts with `adb shell input keyevent`: injected keys skip the accessibility key
  filter. On an emulator, use `adb root` and `sendevent` on its keyboard device (see
  ARCHITECTURE.md › Testing), then `adb unroot`.
