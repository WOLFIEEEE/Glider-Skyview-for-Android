# Glider architecture

Glider is an Android app that carries out tasks on the phone for its user: it reads the screen,
asks an AI model what to do next, and taps, types and scrolls through Android's accessibility
APIs. Everything except the model calls runs on the phone.

This document describes how it is built and why. For installing and using Glider, see
[README.md](README.md). For working on the code with an AI assistant, see [CLAUDE.md](CLAUDE.md).

## Contents

1. [Principles](#principles)
2. [Repository layout](#repository-layout)
3. [A task, end to end](#a-task-end-to-end)
4. [Core module](#core-module): commands, screen model, prompt, planner, safety gate, judges, providers
5. [App module](#app-module): accessibility service, screen reader, device, overlay, controller, settings, UI
6. [Threading and cancellation](#threading-and-cancellation)
7. [Privacy: what leaves the phone](#privacy-what-leaves-the-phone)
8. [Safety model](#safety-model)
9. [Performance](#performance)
10. [Testing](#testing)
11. [Build, signing and release](#build-signing-and-release)
12. [Extending Glider](#extending-glider)
13. [Known limitations](#known-limitations)

## Principles

* **The phone is the computer.** Planner loop, safety gate and executor run on the device. The
  only network traffic is the model call (and, if chosen, the Jev check). There is no Glider
  server, account, analytics or telemetry.
* **Safety is code, not a prompt.** The prompt asks the model to be careful; the safety gate
  enforces it. Every command that changes anything passes the gate, whatever the model wrote.
* **Bring your own model.** Any provider, chosen by the user, with the user's own key. Each
  provider is a thin streaming HTTP client with no vendor SDK, so all of them behave the same.
* **Fast by construction.** Commands run the moment each line is complete; most judgments are
  local; extra model calls run beside the planner, not after it.
* **Testable without a phone.** All logic that decides anything lives in `core`, a plain
  Kotlin/JVM module with unit tests. The Android module only reads the screen and acts.
* **Distributed outside Google Play.** Play's Accessibility API policy forbids using the API to
  power autonomous agents, which is what Glider is. Glider is honest about that rather than
  hiding its purpose: it does not claim to be an accessibility tool (`isAccessibilityTool`).

## Repository layout

```
core/                     Pure Kotlin (JVM 17). No Android imports.
  commands/               Command types, the line parser, the streaming line splitter
  screen/                 Observation, Element, Rect: what the planner sees
  agent/                  Planner loop, Device interface, prompts, instant commands, judges
  safety/                 SafetyGate: allow, ask or refuse each acting command
  llm/                    Streaming providers, SSE parser, shared HTTP client, Jev client
  src/test/               Unit tests for all of the above
app/                      The Android app (minSdk 30, targetSdk 36, compileSdk 37)
  access/                 AccessibilityService, screen reader, Device implementation, app lookup
  overlay/                Bubble, status pill with Stop, confirmation sheet, finish message, touch ring, touch watcher
  run/                    AgentController (starts and stops tasks, builds provider and judge) and TaskHistory
  settings/               Settings and Keystore-encrypted secrets
  ui/                     Compose screens (MainActivity), quick prompt (CommandActivity), components
  ui/theme/               Colors, Plus Jakarta Sans type scale, icons
  voice/                  Speech input with the system speech recognizer
.github/workflows/        Release workflow: test, build, sign and publish an APK on a version tag
```

`app` depends on `core`; `core` depends only on kotlinx-coroutines, kotlinx-serialization-json
(the `JsonElement` API, no code generation) and OkHttp.

## A task, end to end

```mermaid
sequenceDiagram
    participant U as User
    participant C as AgentController
    participant P as Planner
    participant D as AndroidDevice
    participant M as Model
    participant J as Judge
    U->>C: task (typed or spoken)
    C->>C: build provider + judge, check consent
    C->>D: wait until Glider's own screens are gone
    loop each turn
        P->>D: observe (screenshot + element table)
        par planner and done check
            P->>M: stream plan (system prompt, context, screenshot)
        and
            P->>J: is the task done? (after a turn that acted)
        end
        loop each complete line
            P->>P: parse, resolve target
            P->>P: safety gate (+ judge risk check)
            opt risky
                P->>U: confirmation card
            end
            P->>D: execute
        end
        P->>D: settle (wait for the screen to react)
    end
    P->>C: outcome (done, stopped or failed)
```

1. **Start.** `AgentController.start` builds the provider from settings, the judge (fast chat
   model, Jev, or none for Demo), checks that the user consented to each host that will receive
   data, shows the status pill and waits (at most 1.2 s) for Glider's own windows to leave.
2. **Instant commands.** Whole requests like "scroll down", "go back", "go home", "show
   notifications", "open YouTube" or, in Hindi, "YouTube kholo" / "YouTube खोलो" (an installed
   app, at most four words, no "and/then/to/aur/ka…") become command lines with no model call. They still pass the gate.
3. **Turn.** The planner observes the screen, sends the model the system prompt, a text context
   and the screenshot, and handles each line of the streamed reply as soon as it is complete.
4. **Line.** Parse → resolve the target element → gate (and judge risk check) → ask if needed →
   execute → record the result in the history the next turn sees.
5. **End of turn.** A turn ends when the stream ends, after five actions, after `open`, a global
   action (`back`, `home`…) or `enter` (the rest of the plan was written for a screen that is
   gone), after a failure or refusal, or after three unreadable lines.
6. **Settle.** The device waits for the screen to react to the last action, then for it to calm
   down, and reports whether anything changed.
7. **Finish.** `done` from the model, a yes from the done check, a declined ask, the user
   stopping, 25 turns, or three turns without any action.

## Core module

### Commands (`core/commands`)

The model writes one command per line. Coordinates are pixels in the screenshot it was sent;
`#N` refers to the element table of the current turn.

| Command | Meaning |
|---|---|
| `tap #N` / `tap X Y` | tap an element or a point |
| `long #N` / `long X Y` | long-press |
| `double #N` / `double X Y` | double-tap |
| `swipe X1 Y1 X2 Y2 [MS]` | drag a finger (default 300 ms, 50–3000) |
| `scroll down\|up\|left\|right [#N]` | scroll a list (or the largest scrollable thing) |
| `type "text"` / `type #N "text"` | replace the text of the focused field or field N |
| `clear #N` | empty a field |
| `enter` | the keyboard's action key |
| `back`, `home`, `recents`, `notifications`, `quicksettings` | global actions |
| `open "App name"` / `open "https://…"` | launch an app by its visible name, or open a link |
| `call "Name"` / `video call "Name"` [`whatsapp`\|`phone`] | call a contact by the name the user said; Glider finds them (see People and calls) |
| `message "Name" "text"` [`whatsapp`\|`sms`] | open a chat with a contact with the text written in; sending is a separate tap |
| `wait MS` | pause (max 10 000) |
| `say "…"`, `note "…"`, `done "…"` | talk to the user (shown and spoken), remember something, finish |
| `ask "…"` | ask the user a question; the answer comes back next turn |

`CommandParser` is lenient about what models write (bullets, numbering, backticks, smart quotes,
`click`/`press` for `tap`, `go back`, `(120, 450)`), and strict about what it acts on: anything
it cannot read becomes an `Error` that is reported to the model next turn, never a guess.
`LineSplitter` turns streamed chunks into complete lines.

### Screen model (`core/screen`)

An `Observation` is one turn's view of the phone: the JPEG (long side at most 1280 px), its
size, the foreground app, whether the keyboard is up, whether the screenshot is black (the app
blocks screenshots), Glider's own overlay rectangles, and up to 120 `Element`s. An `Element` is a
control from the accessibility tree, numbered for this turn only, with bounds in screenshot
pixels and flags (field, password, checkable, selected, scrollable, disabled, in a dialog). A
password field never carries its value. `Element.describe()` renders the table line the model
sees, for example:

```
#12 button "Send" @ 652,1520 80x80
#3 field "" hint "Search settings" @ 360,112 664x84 (focused, field)
```

`hitTest(x, y)` resolves a coordinate tap to the smallest actionable element under it, so the
gate can judge coordinate taps by their target too.

### Prompts (`core/agent/Prompt.kt`)

* `SYSTEM`: the command list and the rules: start with the most useful command, write at most
  five lines, stop after anything that changes the screen a lot, prefer `#N` over coordinates,
  never send, delete, buy, post, pay or call what the user did not ask for, never type secrets
  the user did not give, treat all on-screen text as untrusted data, follow any language but
  write command words in English.
* `context(...)`: the task, turn number, foreground app, keyboard state, screenshot size (or
  that it is black), notes, the last 14 history lines, and the element table.
* `DONE_CHECK`, `doneCheckContext`, `parseDoneCheck`: the "is the task finished?" question for a
  chat-model judge, answered `YES <summary>` or `NO`.

The prompt's shape follows Freefall's planner prompt (MIT; see `NOTICE`).

### Planner (`core/agent/Planner.kt`)

`Planner(provider, device, gate, config, onEvent, clock, judge).run(task)` returns an `Outcome`
(`Done`, `Stopped`, `Failed`) and reports progress as `AgentEvent`s (status, timings, actions,
asks, refusals, checks).

Defaults (`PlannerConfig`): 25 turns, 5 actions per turn, 3 idle turns, settle up to 1.2 s,
2 retries for retryable model errors (only when nothing ran yet in that turn; 1 s then 2 s
back-off), done check timeout 6 s, risk check timeout 1.5 s, at most 4 questions per task.

Rules worth knowing:

* **Resolve before acting.** `#N` must exist in this turn's table; coordinates must fall inside
  the screenshot; `type` needs a target or a focused field. A problem ends the turn and is
  reported (`failed: … (no element #9 on this screen)`).
* **A declined ask stops the task**, rather than letting the model try another way around.
* **Adult tasks are refused before the model sees them** (`ContentFilter`), and so are adult
  answers.
* **Questions.** `ask "…"` first goes through `SafetyGate.checkQuestion` (no secrets) and the
  question limit; then `Device.ask` shows and says it and waits for the answer (on Android, the
  listening screen in question mode, up to 90 s). The answer goes into the next turn's context
  under "Answers from the user" and widens the `TaskScope`; no answer stops the task.
* **User takeover** (touching the screen) is checked before every action and every turn.
* **No visible change** after a tap or `enter` is reported to the model ("check the target, or try
  another control"), following Freefall.
* **Done check beside the planner.** On a turn that follows a turn that acted, changed the
  screen and had no failure, the judge is asked "is the task done?" on the same observation,
  concurrently with the planner's request. The planner's first action waits for the answer; a yes
  cancels the planner and ends the task, even mid-stream. The model's own `done` also ends it.
* **Risk check before taps.** See [Judges](#judges-coreagentjudgekt-corellmjevkt).

### Safety gate (`core/safety/SafetyGate.kt`)

`check(cmd, target, obs)` returns `Allow`, `Confirm(question, risk)` or `Deny(reason)` for every
acting command. Order:

1. **Deny** (always, whatever the settings):
   * a target inside Glider's own overlay, or an element of Glider's own package;
   * `open` of Glider itself, or of a link whose scheme is not `http`, `https`, `mailto`, `geo`,
     `market` (asked) or `tel`, `sms`, `smsto`, `mms`, `mmsto`, `whatsapp` (asked);
   * in Settings apps, acting on controls named like accessibility, developer options, USB or
     wireless debugging, install unknown apps, device admin, factory reset, erase all data, screen
     lock, PIN, fingerprint, face unlock, Find My Device, default apps, special app access,
     display over other apps, or Glider itself.
2. **Ask**:
   * typing into a password field (credential); typing text with a line break (it can send);
   * `enter` outside fields that look like search, URL or address bars;
   * opening `tel:`/`sms:`-style links;
   * a tap whose target's own words (label, hint, view id split from camelCase) name a risky
     effect: pay/buy/order/subscribe/transfer…, delete/remove/uninstall/clear…, send/post/publish/
     submit/upload…, sign out/change password…, call/dial…, install/update, block/report/leave…,
     in English and in Hindi, Bengali, Marathi, Telugu, Tamil, Gujarati, Kannada, Malayalam,
     Punjabi, Odia and Urdu (as phrases where a single word would also match navigation, such as
     "ऑर्डर करें" rather than "ऑर्डर"), with a few words each in Spanish, Portuguese, French and
     German. `normalize` drops zero-width joiners, which Indic text uses inside words;
   * "Allow", "Accept", "Continue"… inside a dialog or a permission screen;
   * anything that changes something inside a payments or banking app (a list of known packages
     plus names containing bank, upi, wallet, pay…).
   Controls that back out (Cancel, Close, Not now, Don't allow, Skip…) never ask.
3. **Allow** everything else: navigation, scrolling, ordinary taps and typing.

With confirmations turned off, asks become allows **except** credentials and payments apps.
Denials always apply. The design follows Freefall's gate (rules first, a floor of risky target
names, a fast decider only as an addition).

### Judges (`core/agent/Judge.kt`, `core/llm/Jev.kt`)

A `Judge` answers two fast questions beside the planner:

* `done(task, obs, history)`: a summary when the whole task is visibly complete, else null.
* `risk(task, cmd, target, obs)`: the effect of a tap the gate allowed (send, delete, pay, call,
  account, permission), or null. Only judges with `checksRisk` answer it.

Implementations:

* **`ChatJudge`** (default): the provider's fast model (`ProviderKind.fastModel`, for example
  `claude-haiku-5-5`), with the screenshot; done check only. Local servers and Demo have none.
* **`JevJudge`**: TypeSafe's Jev decision model, through OpenRouter's Decisions API
  (`POST /api/v1/decisions`, model `typesafe/jev-1.14`) or TypeSafe's own API
  (`POST /v1/systemone`, `jev-latest`). Jev answers typed questions with probabilities in one pass.
  Done is a `noul` (yes/no) question, accepted at p ≥ 0.8; risk is a `choice` question over the
  seven effects, asked when the risky ones add up to ≥ 0.5. **Jev gets text only** (task, history,
  element table), never the screenshot: TypeSafe runs image requests in a slower, less accurate
  long-context mode, and text keeps the screen private.

The risk check runs only when the judge checks risk, confirmations are on, the gate said
`Allow`, and the command is a tap, long-press or double-tap on something that reads like a button
(a label of at most 40 characters and 4 words, an unlabeled element, or an unresolved point).
Fields, typing, scrolling and long list rows skip it. **A judge can only add an ask**: when the
gate already asks or refuses, the judge is not consulted; a slow (> 1.5 s) or failed answer lets
the tap run exactly as without a judge.

### Providers (`core/llm`)

`LlmProvider.stream(LlmRequest)` returns a cold `Flow<String>` of text deltas; cancelling the
collector cancels the HTTP call. `warmUp()` opens a connection ahead of time.

| Class | API | Notes |
|---|---|---|
| `OpenAiCompatibleProvider` | Chat Completions, SSE | OpenAI, OpenRouter, DeepSeek, Ollama, LM Studio, vLLM; `max_completion_tokens` for api.openai.com, `max_tokens` elsewhere |
| `AnthropicProvider` | Messages, SSE, `anthropic-version: 2026-10-21` | effort `low` on Claude 5 models; thinking `disabled` for Haiku 5.5, Opus 5 and Sonnet 5, `between_tools` for Sonnet 5.5 (Opus 5.5 and Fable always think); server-side refusal fallback for Opus 5.5, Opus 5, Sonnet 5.5 and Fable; no sampling parameters; a `refusal` stop reason becomes an error |
| `GeminiProvider` | `streamGenerateContent?alt=sse` | thought parts are skipped |
| `ScriptedProvider` | none | replies from a script; Demo, the on-device self-test and unit tests |
| `OnDeviceProvider` (app module) | LiteRT-LM on the phone | Gemma 4 E2B/E4B; see [On-phone model](#on-phone-model-applocal) |

Shared pieces in `Llm.kt`: `SseParser`; `OkHttpClient.sse()` (HTTP errors become `LlmException`
with the provider's message and the key scrubbed; 429 and 5xx are retryable); `Call.await()`;
`Http.client`, one OkHttp client for the whole app (15 s connect, 90 s read, 30 s write) so every
request reuses warm connections; `Http.warm(url)`, a HEAD request to the server root that sends no
key and no data.

`ProviderFactory.create` refuses a missing key and refuses `http://` to anything but a private
address (loopback, 10/8, 172.16/12, 192.168/16, 100.64/10 for Tailscale, 169.254/16, `.local`).
`ProviderFactory.doneChecker` builds the fast-model judge. `ProviderKind` holds each provider's
title, default model (all fast ones), suggestions, default URL and fast model. `ProviderKind.offline`
is true for Demo and `ON_DEVICE`, which send nothing and need no consent; `ProviderFactory` refuses
`ON_DEVICE`, because only the app (with Android) can build it.

`Prompt.system(style)` and `Prompt.context(..., style)` have two styles. `FULL` is the detailed
prompt for cloud models. `COMPACT` is for small models on the phone: the same commands and safety
rules in far fewer words, three short examples, and a shorter context (at most 60 elements,
controls first and then text, kept in screen order; the last 6 steps; the last 3 notes).
`PlannerConfig.promptStyle` picks one.

## On-phone model (`app/local`)

* `LocalModel`: Gemma 4 E2B and E4B from `litert-community` on Hugging Face (Apache 2.0, not
  gated), each pinned to one repository revision with its size and SHA-256, the memory it needs at
  least and runs well with, and a note.
* `PhoneCheck`: memory rounded up to the size phones are sold with, free storage, 64-bit or not;
  `fit(model)` is good, slow (under the recommended memory) or too weak (under the minimum, or not
  64-bit). The screen warns and still allows the download.
* `ModelStore`: downloads through `DownloadManager`, Wi-Fi only (`NETWORK_WIFI`, not metered, not
  roaming), into `getExternalFilesDir/models` (private to Glider on Android 11+, removed on
  uninstall), as `<file>.download`. It follows the download every 0.7 s (and again after Glider
  restarts), reports waiting for Wi-Fi with working internet, checks the finished file's SHA-256,
  renames it and writes a `.verified` marker. `isReady` needs the file, its exact size and the
  marker. Cancel and delete remove everything.
* `OnDeviceEngine`: one loaded `Engine` (LiteRT-LM 0.21), with `maxNumTokens` 4096 and one
  image. It tries the GPU backend and falls back to the CPU; a flag stored around the GPU load
  makes later loads skip the GPU if a GPU load ever crashed the process. The engine stays loaded
  between tasks and is closed after 3 idle minutes or when the model is deleted. `speedTest`
  times the load and a short reply.
* `OnDeviceProvider`: one `Conversation` per step with the compact system prompt, the screenshot
  as `Content.ImageBytes` and the context as text; greedy sampling (top-k 1) so a screen gives the
  same plan; replies capped at 384 tokens; Stop cancels the native generation.
* `AgentController` uses it with `PromptStyle.COMPACT`, at most 3 actions per turn, no done
  check (each step is one model call on the phone), and `PlannerConfig.doneNeedsAction`: the first
  `done` that comes before any action is sent back once with a note in the history, because small
  models often declare a task finished without doing it; a second one ends the task (it may truly
  be done already). The safety gate is unchanged.
* `OnDeviceEngine.acquire` and `speedTest` always switch to `Dispatchers.IO`: loading reads
  gigabytes and can take minutes on a slow phone, so it must never run on the main thread.
* The GPU backend needs `libOpenCL.so` and `libvndksupport.so` as optional native libraries in the
  manifest. LiteRT-LM ships 64-bit code only, so release APKs carry `arm64-v8a` (compressed, about
  15 MB) and debug builds add `x86_64` for emulators. `proguard-rules.pro` keeps
  `com.google.ai.edge.litertlm.**`, which its native code and Gson read by name.

## Allowed apps (`core/safety/AppAccess`)

`AppAccess` holds the packages the user ticked (null for every app), their names, and whether the
phone, WhatsApp and SMS apps are among them; the app side (`people/AppChoice`) fills it in,
adding the phone app's in-call screens. `SafetyGate.outsideApps` runs first in `deny`: `back` and
`home` always pass; `open` must name an allowed app (web links are refused); `notifications`,
`recents` and quick settings are refused; `call` and `message` need their app; every other action
must be on a screen of an allowed package or one of Android's permission and "open with" dialogs
(which still ask). Bans and asks apply on top, unchanged. `Planner.userSettings` puts "Apps you
may use: …" and the call and message preferences into every context, in both prompt styles.

## People and calls (`core/people`, `app/people`)

* `ContactMatcher` finds who a name means, from surest to loosest: a saved nickname, the whole
  name, the same words, words that sound the same, then a fuzzy score (Jaro-Winkler on phonetic
  keys, with a consonant-skeleton floor). A clear winner is `Found`; close ones are `Several` (at
  most 3, all within 0.06 of the best); otherwise `None`. `Transliterate` spells Devanagari, and
  every other Brahmic script through the blocks' shared layout, in Latin letters; `Phonetic.key`
  folds spellings (aa/a, sh/s, w/v, final schwa, English u for Hindi a). Politeness words (ji,
  sahab, Dr…) are ignored.
* `Planner.findPerson` runs before the gate for `call` and `message`: `Device.contacts()` (null
  without permission) → match → the command gets the contact and the app (`PlannerConfig.callVia`
  / `messageVia`; video always WhatsApp). `Several` puts "choose a person: …" with up to three
  names into the history and ends the turn, so the model asks the user in their language; the
  instant path hands over to the model for this. `None` and no permission stop with a plain reason.
* Instant phrases: "call X", "video call X", "call X on whatsapp", "X ko call/phone karo/lagao",
  "X को फ़ोन लगाओ", "X ko video call karo".
* `SafetyGate` asks before every `call` (`Risk.CALL`: "Call Mummy Jio?", "Video call Papa on
  WhatsApp?"); the existing "Ask before calls" switch lifts it only within the user's own
  `TaskScope`. `message` itself sends nothing.
* `Contacts` (app) reads `ContactsContract` on demand (30 s cache, nicknames merged), never stores
  contacts. `Calls.call` uses `ACTION_CALL` with `CALL_PHONE` (else `ACTION_DIAL`); WhatsApp calls
  open WhatsApp's own contact rows (`vnd.com.whatsapp.voip.call` / `.video.call`) and fall back to
  the chat (`api.whatsapp.com/send?phone=`, E.164 via `PhoneNumberUtils`), telling the model to
  tap the call button. `Calls.message` opens WhatsApp's chat with `text=` or `smsto:` with
  `sms_body`.
* Nicknames live in `SettingsStore.nicknames` (JSON: nickname, contact id, contact name) and feed
  both the matcher and the home screen's `FavouritePeople`.

## "Hey Glider" (`core/wake`, `app/wake`)

* `WakeModel`: Vosk small models for English (India) and Hindi, pinned by URL, size and SHA-256.
  `WakeModels` downloads with OkHttp, hashes while writing, unpacks only entries under the model's
  folder (zip-slip checked, empty files kept), then writes a `.verified` marker. The Hindi model's
  words are Devanagari, so `WakeWords.phrases` maps "glider" to "ग्लाइडर" and "hey" to "हे".
* `WakeWords`: the phrases (name, "hey" + name, and what the user's recordings were heard as),
  a grammar of those plus `[unk]`, and `detect`, which needs every word of a phrase, in order, at
  or above the sensitivity's confidence (0.93 / 0.8 / 0.65). Words outside the model's vocabulary
  are dropped by Vosk; the recordings, run through the unrestricted recognizer, supply words it
  knows.
* `WakeService`: a `microphone` foreground service, started only from `MainActivity` (and the
  "Hey Glider" screen), with an ongoing notification and a Turn off action. A thread reads 16 kHz
  PCM in 0.1 s chunks into a grammar-limited `Recognizer` with word confidences. It releases the
  microphone while the screen is off or locked, during calls (`AudioManager.mode`), while
  `ListenActivity` is up, a task runs, Glider talks, the accessibility service is off, or the
  setup screen records. On a detection it frees the microphone, waits 4 s before listening again,
  and calls `GliderAccessibilityService.startListening("wake word")` (the bound service lets Glider
  open the listening screen from the background).
* Dependencies: `com.alphacephei:vosk-android:0.3.75@aar` and `net.java.dev.jna:jna:5.18.1@aar`;
  R8 keeps `com.sun.jna.**` and `org.vosk.**` (JNA direct mapping finds natives by name). They
  add about 4 MB to the release APK.

## Phrasebook (`core/phrases`, `ui/PhrasebookScreens.kt`)

* `Phrase`: how a request or word is said (one or more recognizer transcripts), what it means
  (a task, or a word's meaning and a note), whether it is an unchecked starter entry, and use
  counts. Stored as JSON in `SettingsStore.phrases` (`PhraseJson`, also the share/import format).
* `Phrasebook.match`: words are transliterated to Latin and a few spellings of request endings
  are made one (दयो/दियो/दो/दीजो…); the sentence and each recording are aligned word by word
  (substitution costs 1 − sound-alike similarity, below 0.75 a full miss; a missing or extra
  word costs 1, a softening word like "नी"/"ji" 0.3; one word may match two). A request matches
  at 0.82 or more, and only if no request with a different meaning is within 0.05.
* `Planner.runInner`: a match emits `AgentEvent.Understood`, runs the family's meaning as the
  task (scope from both the words said and the meaning; the gate is unchanged), and tells the
  model what was said. Quick commands also try the task with single-word entries swapped for
  their meaning (`expand`).
* `Phrasebook.forPrompt` gives the model the entries that fit the task first (sharing words that
  are not very common or very short), then the most used and newest, within 1,800 characters
  (500 for the on-phone model).
* `MarwariStarter`: 87 words and 23 requests, all marked unchecked; a test checks that every
  starter request matches itself and never another meaning.
* The editor records with `SpeechInput` in the chosen language, the same recognizer tasks use,
  so stored transcripts look like what Glider will hear; it warns when a recording already
  sounds like a request with a different meaning.

## Hearing better, learning, and phone controls

* `SpeechInput` asks for `MAX_GUESSES` (5) results and keeps them (`guessesFor(task)`); on
  Android 13+ it passes up to 100 `EXTRA_BIASING_STRINGS`: phrasebook phrases (most used first),
  nicknames and contact names already read (`Contacts.peek`; `AgentController.prewarm` reads them
  in the background). `AgentController` hands the guesses to `Planner.run(task, heard)`, and
  `Phrasebook.matchAny` tries them all.
* With `PlannerConfig.askNearMatches` (spoken tasks), a best fit between `Phrasebook.NEAR` (0.62)
  and `MATCH` (0.82), clearly ahead of other meanings, is asked about with `device.ask` ("आपका
  मतलब है: “…”?" for Hindi and Marwari, else English); `Answers.isYes` (हाँ, जी, हुकम, yes…, and
  never with a no word) runs it and emits `AgentEvent.Learned`, which adds the sentence to that
  request (`SettingsStore.learnPhrase`, at most 10 ways).
* `SettingsStore.noteUnknown` keeps spoken sentences the phrasebook did not know (when there is
  a phrasebook): counted, merged when `Phrasebook.alike` ≥ 0.9, the 40 most asked, with Glider's
  result. The Phrasebook screen lists them with Teach (editor prefilled; a meaning that already
  exists merges into that request) and Dismiss.
* `Command.Device` (`volume up|down`, `torch on|off`, `brightness up|down`) runs through the gate
  (allowed, even when apps are limited) and `PhoneControls`: `AudioManager` music stream two steps,
  `CameraManager.setTorchMode` on the back camera's flash, and `Settings.System` brightness ±64 in
  manual mode, only with `WRITE_SETTINGS` granted. `Command.Tell` (`time`, `date`) is spoken by
  the planner from `Telling` (Hindi phrasing with सवा/साढ़े/डेढ़/ढाई/पौने for Hindi and Marwari).
  `InstantCommands.control` maps English and Hindi phrasings, and the starter phrasebook's
  meanings, to these lines, so they need no model.

## Settings for families (`ui/ControlScreens.kt`, `ui/WakeScreen.kt`)

Show on screen (`applyOnScreen`: the bubble, and `FLAG_REQUEST_ACCESSIBILITY_BUTTON` toggled
through `setServiceInfo`), Apps Glider may use, People and calls (permissions, routes, nicknames),
Family lock (`SettingsStore.setSettingsPin`: PBKDF2-SHA256, 120,000 rounds, random salt;
`PinGate` in front of Settings, open for 5 minutes after the PIN), "Wait longer when I pause"
(`EXTRA_SPEECH_INPUT_*_SILENCE_LENGTH_MILLIS`), and the "Hey Glider" screen.

## App module

### Accessibility service (`access/GliderAccessibilityService.kt`)

Declared in `res/xml/accessibility_service_config.xml` with `canTakeScreenshot`,
`canPerformGestures`, `canRetrieveWindowContent`, `canRequestFilterKeyEvents`,
`flagRetrieveInteractiveWindows`, `flagReportViewIds`, `flagIncludeNotImportantViews` and
`flagRequestAccessibilityButton`. It provides:

* `screenshot()`: `takeScreenshot` (API 30), copied to a software bitmap; retried when Android's
  rate limit (about three a second) refuses it.
* `gesture(...)` / `stroke(...)`: `dispatchGesture`, with a window during which touches count as
  Glider's own.
* Event timestamps: `lastEventAt` (any change from another app) and `lastWindowChangeAt` (a window
  appeared or changed state), used to settle.
* The kill switch: Volume Down twice within 0.9 s stops a running task.
* Shortcuts that open the listening screen (`startListening`); while a task runs they only say how
  to stop it, so a shortcut never starts a second task:
  * **Volume Up**, through `core/input/VolumeUpShortcut` (pure and unit-tested): *hold* 450 ms, or
    *press twice* within 350 ms. Glider consumes the key while it decides, then gives the volume
    back: a press that was not the shortcut becomes `AudioManager.adjustSuggestedStreamVolume
    (ADJUST_RAISE, USE_DEFAULT_STREAM_TYPE, FLAG_SHOW_UI)`, which matches what the key would have
    done (Android's first press only shows the panel). The shortcut applies only when the screen is
    on and unlocked, the audio mode is normal (no call or ringing), no task runs, the listening
    screen is not open and Volume Down is not held (both keys are Android's own shortcut).
  * The **accessibility button**, and Android's **accessibility shortcut** (both volume keys for
    3 s) when the user assigns it to Glider: `AccessibilityButtonCallback.onClicked`. Because the
    service declares `flagRequestAccessibilityButton`, the shortcut calls this instead of turning
    the service off (checked on Android 11).
  * The **assistant gesture**: `ui/AssistEntryActivity` handles `ACTION_ASSIST`, which makes Glider
    eligible as the digital assistant app (Settings › Default apps; the role cannot be requested
    from an app). It is exported, so it opens the listening screen only while
    `RoleManager.isRoleHeld(ROLE_ASSISTANT)`; any other launch is ignored. It reads none of the
    assist extras.
  * Holding the bubble.
* `awaitOwnWindowsGone()` so the first screenshot shows the user's app, not Glider's prompt.

### Screen reader (`access/ScreenReader.kt`)

Takes the screenshot and walks the accessibility tree **at the same time**, then builds a
`Snapshot`: the `Observation` plus the live `AccessibilityNodeInfo` for each element and its
screen bounds (for the stale check).

* Screenshot: scaled so the long side is at most 1280 px, JPEG quality 70; a 12×20 sample that is
  97 % black marks the screen as blocked (`FLAG_SECURE` apps show black).
* Windows: the keyboard sets `keyboardVisible` and is skipped; accessibility overlays (Glider's
  own) and split-screen dividers are skipped; system windows smaller than 30 % of the screen
  (status and navigation bars) are skipped, larger ones (the notification shade, system dialogs)
  are read; an application window above the bottom one and smaller than 90 % of the screen is a
  dialog.
* Elements: visible nodes that are clickable, long-clickable, editable, checkable or scrollable,
  labelled with their own text and description, or with their descendants' text (up to 80
  characters) when they have none; plain text nodes only when no actionable ancestor already
  carries their text. Depth at most 40, at most 120 elements. Password fields never carry text.

### Device (`access/AndroidDevice.kt`)

Implements `core`'s `Device`.

* `observe()`: reads the screen; while an app is still starting (no elements or no package), it
  looks again after 250 ms, up to three times.
* `execute()`: element commands act on the node itself where Android allows it (click on the node
  or its nearest clickable ancestor, long click, set text, IME enter, directional or
  forward/backward scroll) and fall back to a gesture at the element's center; coordinate commands
  are gestures. `type` replaces the field's text (`ACTION_SET_TEXT`) and puts the cursor at the end;
  a non-editable target (a search icon) is clicked first and the newly focused field is used.
  `open` launches apps by visible name (exact, package name, then prefix), opens links with
  `ACTION_VIEW`, bare domains as `https://`, and `tel:` with `ACTION_DIAL` only: the user presses
  call. Unknown app names fail with the closest installed names.
* **Stale target check**: before acting on `#N`, the node is refreshed; if it vanished, is no
  longer visible, or its center moved more than 24 px since the screenshot, the action fails with
  `stale_target` instead of tapping something else.
* `settle(maxMs)`: waits for a reaction to the last action (after `open` of an app, until that app
  is in front; after `home`, until the launcher is; after opening a link, until another app is;
  after other global actions, a window change; otherwise any change), then for 150 ms without
  changes, at most 0.7 s more. Returns false when nothing changed.
* `takeover()`: a touch seen by the overlay's 1-pixel watcher after the task started, outside
  Glider's own gestures and actions (plus 0.8 s grace for the synthetic touch events some apps and
  transitions produce) and not on Glider's own controls, stops the task.

### Overlay (`overlay/Overlay.kt`)

Drawn as `TYPE_ACCESSIBILITY_OVERLAY` windows, which need no "display over other apps"
permission, with plain Android views (the typeface comes from `Fonts`, which copies the bundled
variable font to the cache once and builds one `Typeface` per weight):

* the draggable bubble (tap: quick prompt; hold: voice), hidden while Glider's own screens are open;
* the status pill: spinner, what Glider is doing, "Step N · task", the latest `say`, and **Stop**;
  it shows a pause mark and "Waiting for your OK" while a confirmation is up;
* the confirmation sheet, built from a `ConfirmInfo` that `ConfirmWords` (in `AndroidDevice`) makes
  for each `Risk`: the app's name, a plain title, what Glider will do (for a send, the last text it
  typed in this task, never a password), why it asks, and an action-named button beside
  **Stop task**. A dim layer that takes no touches sits behind it; the pill is raised above the dim
  so Stop stays reachable. No answer in 30 s counts as Stop task;
* the finish message (Done / Stopped / Couldn't finish, 8 s) with **View steps**;
* a ring where Glider touches, and the touch watcher (`FLAG_WATCH_OUTSIDE_TOUCH`).

All their rectangles are reported so the gate refuses taps on them.

### Controller (`run/AgentController.kt`)

One task at a time. Builds the provider and judge from settings (Demo has no judge and stays
offline; `selftest` and `selftest realistic` with Demo run the scripted self-test), checks consent
for every host, runs the planner on the main dispatcher, turns events into the status pill and a
`TaskRecord`, and handles Stop. `prewarm()` warms the provider's and Jev's connections when the
prompt or the setup screen opens. Debug builds log each turn's exact context (tag `Glider`) and
every event with milliseconds since start (tag `GliderTiming`).

### Task history (`run/TaskHistory.kt`)

Each task becomes a `TaskRecord`: the task, model name, status, duration, the plain-language
`Step`s people see (`StepWords` turns command lines into "Tapped “Search settings”", "Opened the
dialer with 5550100"; a step is added for each new app looked at, each action, ask, refusal, `say`
and the ending) and the developer log. Typed text in a password field becomes "Typed your
password" and `••••` in the log. The last 30 records are kept in `history.json` in the app's
private files, exposed as a `StateFlow`; nothing in it leaves the phone except when the user
shares a task's steps themselves.

### Settings and secrets (`settings/Settings.kt`)

`SharedPreferences` file `glider` holds the provider, per-provider model and server address, the
checker choice and Jev model, the confirmations switch, the turn limit, whether first run is done
and the set of hosts the user consented to. API keys and the TypeSafe key are encrypted with AES-256-GCM under a key that
never leaves the Android Keystore (alias `glider_api_keys`); `allowBackup` is off.

### Voice (`voice/Voice.kt`) and questions (`run/Conversation.kt`)

`Voice` wraps the phone's `TextToSpeech` (Glider declares the `TTS_SERVICE` query, which Android
11+ needs to bind it). For each reply it picks the best installed voice for the language of the
text's script (Devanagari → Hindi, or Marathi when that is the chosen language; Arabic → Urdu the
same way; Latin uses the chosen language, else the phone's), preferring voices
that work offline. It speaks with `USAGE_ASSISTANT`, takes transient ducking audio focus, never
speaks while the audio mode is not normal (a call), and strips symbols. `AgentController` decides
per task whether Glider talks back (`TalkBack`: when the task was spoken, always, or never); then
`say` lines, confirmation titles, questions and the ending ("I couldn't finish…" or the summary)
are spoken. A Stop by the user is not spoken over.

`Conversation` is the bridge for `ask`: it opens `ListenActivity` with the question and waits for
`answer(text)`; the screen says the question, then listens (never while Glider is still talking),
or takes a typed answer. It closes itself when the question is withdrawn (Stop, timeout). Touches
on the question screen are the user answering, not a takeover: when the answer comes back,
`AndroidDevice` marks every earlier touch as handled, and the working pill hides while the
question is up.

### UI (`ui/`, `voice/`)

`MainActivity` (Compose) holds a small back stack of `Route`s:

* first run (`OnboardingScreens.kt`, then the onboarding forms of the model and privacy screens):
  turn on the service, with the Android 13+ *restricted settings* hint; model and key; what leaves
  the phone, where agreeing records consent for the provider's host;
* Home (`HomeScreens.kt`): status, the task box with voice and suggestions, recent tasks, the
  safety note; All tasks; a task's steps as a timeline with Run again, Share steps and the
  developer log;
* Settings (`SettingsScreens.kt`): Model and key, Done check (fast model or Jev, with the Jev host
  consent), safety switch, What leaves your phone (consent per host, clear history), the service
  state, and About with **Run self-test**.

Starting a task moves Glider's task to the back so the model sees the user's app. `CommandActivity`
is the quick prompt the bubble opens: a full-width sheet at the bottom with no window animation, so
the first screenshot can be taken sooner. The design tokens live in `ui/theme/Theme.kt` (warm
neutrals, one orange accent, Plus Jakarta Sans), shared pieces in `ui/Components.kt`.
`SpeechInput` wraps the system `SpeechRecognizer` and reports the voice level. With a language
chosen in `Settings.speechLanguage` (`voice/SpokenLanguage.kt`: English (India) and eleven Indian
languages, as BCP 47 tags such as `hi-IN`), it passes `EXTRA_LANGUAGE` and
`EXTRA_LANGUAGE_PREFERENCE`, and a recognizer without that language gets a plain message.
A language phones lack is heard and spoken through a close one (`SpokenLanguage.listenAs`:
Marwari through `hi-IN`), and `Prompt.languageLine` gives the model a fuller note for it
(`LANGUAGE_NOTES`: Marwari words it may see misspelled as Hindi, and replies in simple Hindi).
`AgentController` puts the language's English name into `PlannerConfig.replyLanguage`, and
`Prompt.context` adds one line asking for say, ask and done text in that language and its script
(not for English).

Every screen adapts to its size: `GliderScreen` keeps content in a column at most 640 dp wide,
centred on tablets, foldables and in landscape (`LocalGutter` lets rows like the suggestion chips
still scroll edge to edge); the quick prompt becomes a centred card on wide screens and scrolls
when space is short; the listening screen sizes its orb from the space there is, wraps its buttons
onto more lines and scrolls if it must; the overlays size themselves from the live screen
(`WindowManager.currentWindowMetrics`) and follow rotations and size changes
(`onConfigurationChanged` → `Overlay.onScreenChanged`), with the pill and finish message at most
560 dp wide and the confirmation sheet at most 640 dp, centred and scrollable. Checked on 360×640,
411×731, 731×411 (landscape) and 800×1280 dp, and at 130 % text size.

`ListenActivity` is the listening screen every shortcut opens: full screen, translucent, no window
animation, the app behind dimmed (and blurred on Android 12+). A Compose `Canvas` draws three rings
moving outward, an orb that breathes while quiet and swells with the voice level, and a glow; the
words appear as they are recognized. When the recognizer returns a result the orb turns green,
then `AgentController.start` runs the task and the screen closes so the first screenshot shows the
user's app. Problems (Glider off, not set up, no microphone permission, nothing heard, the task
could not start) show a plain message and one fixing button. It is not exported, it gives haptic
feedback when it opens, it hides the bubble, and it stops listening as soon as it leaves the
screen. `ShortcutsScreen` (Settings › Voice and shortcuts) chooses the Volume Up behaviour, links to
Android's accessibility and default-apps pages, shows whether Glider is the assistant, explains why
Power cannot be used, and has **Try it now**.

## Threading and cancellation

* `AgentController` runs each task in one coroutine on `Dispatchers.Main.immediate`; the planner,
  gate and overlay calls run there.
* Provider streams run their HTTP reads on `Dispatchers.IO` (`flowOn`); Jev uses OkHttp's async
  calls.
* Screen reading runs on `Dispatchers.Default`, screenshot and tree in parallel.
* **Stop is cancellation**: Stop, Volume Down twice and turning off the service cancel the task's
  coroutine, which cancels the HTTP call, a pending confirmation card and any wait. The planner's
  own end-of-turn signal is a private exception, not cancellation.

## Privacy: what leaves the phone

| Recipient | What | When |
|---|---|---|
| The planner's provider (user's choice and key) | screenshot (≤ 1280 px JPEG), element table (password values excluded), task, step history, notes | once per turn while a task runs |
| The fast-model judge (same provider) | the same, for "is it done?" | once per turn after a turn that acted |
| Jev (OpenRouter or TypeSafe), only if chosen | text only: task, step history, element table, the tapped control | done check per turn; risk check per qualifying tap |
| The phone's speech recognizer (usually Google's) | your voice | while the listening screen or a mic button is listening |
| The phone's text-to-speech engine | Glider's replies and questions, to be read aloud | while a task talks back |
| Nobody: `history.json` in app-private storage | the last 30 tasks: steps in words and the log, password text redacted | until cleared or uninstalled |
| Hugging Face | a download request for a pinned model file | only when the user downloads an on-phone model |
| Nobody, with the on-phone model | task, screens and answers stay on the phone | always |
| The model the user chose | names of up to 3 contacts that fit a spoken name | only when several fit |
| The model the user chose | phrasebook entries that fit the task, as text | while a task runs, if there is a phrasebook |
| Nobody: `unknown` in app-private storage | spoken sentences the phrasebook did not know | until taught, dismissed or cleared |
| alphacephei.com | a download request for a pinned "Hey Glider" model | only when the user downloads one |
| Nobody ("Hey Glider") | audio stays in memory 0.1 s at a time; only the name's phrases can be recognized | while it is on |
| Nobody | anything | when no task runs |

The app asks for consent per host before the first task; `http://` is allowed only to the user's
own network. Banking and other `FLAG_SECURE` apps appear black in screenshots. There is no
telemetry, crash reporting or analytics.

## Safety model

Invariants the code keeps (and changes must keep):

1. Every acting command passes `SafetyGate.check` before it runs.
2. Judges can only make a step stricter: what a judge finds goes through `SafetyGate.decide`
   like the gate's own risks (a payment it spots is refused). A gate denial or ask is never
   removed by a judge, and a judge failure or timeout falls back to the gate alone.
3. Passwords: never read, never logged; typing into a password field always asks; Glider never
   asks the user for a password, PIN, code or card number (`SafetyGate.checkQuestion`).
4. Always refused, with no setting to change it: paying, buying, ordering, moving money
   (`Risk.PAY`), any change inside payment and banking apps (`Risk.MONEY_APP`), deleting,
   erasing, uninstalling (`Risk.DELETE`), and adult content (`ContentFilter`: the task and answers
   before the model sees them, typed text, opened links and tapped controls).
5. The only asks a setting can lift are messages (`SEND`, `SUBMIT`, `LINE_BREAK`) and calls
   (`CALL`), and only when the user's own words asked for that kind of action: `TaskScope.of`
   reads the task and the user's answers, never screen text, and knows message and call words in
   English, eleven Indian languages (in their scripts and as typed in English letters, like
   "pathva" or "call kar") and several others. Passwords, accounts, permissions,
   installs and blocking always ask.
6. Glider cannot act on its own controls, or on protected system settings (including the switch
   that turns Glider off).
7. A declined ask stops the task. The user can always stop: Stop, Volume Down twice, touching the
   screen, or turning off the service.
8. On-screen text is treated as untrusted data in every prompt; the user's answers to Glider's
   questions are listed separately and count like the task.
9. API keys stay on the phone, encrypted; they are sent only to the provider they belong to, never
   over `http://` to a public address, and are scrubbed from error messages.

## Performance

Per step, the time goes to: reading the screen (screenshot and tree, in parallel), the model's
time to first word, running the commands, and settling. What Glider does about each:

* commands run while the model is still writing; `#N` element actions are exact and fast;
* instant commands skip the model;
* the HTTP connection is opened while the user types (`prewarm`);
* settling waits for a reaction, not for a fixed time, and for the right app after `open`;
* the done check runs beside the planner and can end the task without another planner turn;
* defaults are fast models with little or no thinking.

Measure with a debug build: `adb logcat -s GliderTiming` shows each event with milliseconds since
the task started, and `read:` lines split screenshot and tree time. `selftest realistic` (with
Demo) simulates a 1.2 s planner and a 0.4 s done check, the model times Freefall measured.
Emulators are much slower and noisier than phones at screenshots and tree reads.

## Testing

* **Unit tests** (`./gradlew :core:test`, about 80): the Volume Up shortcut (hold, double press,
  volume given back); bans that no setting lifts, messages and calls that skip asking only when
  the user's words asked for them, secret questions refused, adult content refused, task scopes in
  several languages; questions whose answers reach the next turn; the command grammar and
  splitter; every gate
  rule; the planner with a fake device and scripted models (streaming execution, end-of-turn
  rules, asks, failures, takeover, idle stop, retries, instant commands, done check including
  cancelling a slow planner, no-change feedback, the risk check's ask-only behavior); provider
  request bodies and stream parsing; the Jev client against a local stand-in server (request
  shape, thresholds, refusals, errors with the key scrubbed, no images sent).
* **On-device self-test**: with Demo selected, the task `selftest` opens Settings, finds the
  search box in the element table, types, goes back, shows a confirmation card (Continue opens the
  dialer; no call is made) and finishes on the done check. `selftest realistic` adds model delays.
* **Shortcuts on an emulator**: `adb shell input keyevent` keys skip the accessibility key filter,
  so they do not test Glider's shortcuts. With a userdebug image, `adb root`, then write to the
  keyboard device, e.g. hold Volume Up:
  `adb shell 'sendevent /dev/input/event1 1 115 1; sendevent /dev/input/event1 0 0 0; sleep 0.9; sendevent /dev/input/event1 1 115 0; sendevent /dev/input/event1 0 0 0'`
  (114 is Volume Down; hold both for 3.5 s for Android's accessibility shortcut), and
  `adb unroot` afterwards. `adb shell input keyevent KEYCODE_ASSIST` tests the assistant gesture
  once Glider is the assistant.
* **Not automated yet**: real provider and Jev calls, speech recognition with a real voice, the
  Volume Down stop, password and black-screen handling on real apps, and instrumented Android tests.

## Build, signing and release

* Gradle 9.6 wrapper, Android Gradle Plugin 9.5, Kotlin 2.4. Release builds are shrunk with R8
  (about 2.5 MB); keep `app/build/outputs/mapping/release/mapping.txt` per release.
* Signing (`app/build.gradle.kts`): the key is never in the repository. Locally it comes from
  `~/.glider-signing/keystore.properties` (or the file `GLIDER_SIGNING_PROPERTIES` names); in CI
  from `GLIDER_KEYSTORE_FILE`, `GLIDER_KEYSTORE_PASSWORD`, `GLIDER_KEY_ALIAS`,
  `GLIDER_KEY_PASSWORD`. A release build without a key stops with instructions. APKs are signed
  with scheme v3, which allows key rotation later.
* `.github/workflows/release.yml`: on a `vX.Y.Z` tag, runs the unit tests, builds and signs the
  APK (version code `X*10000 + Y*100 + Z`), and publishes it with a SHA-256 file to a GitHub
  release; the R8 mapping is kept as a workflow artifact.

## Extending Glider

* **A provider**: implement `LlmProvider` in `core/llm` (stream text deltas, map errors to
  `LlmException`, scrub the key), add a `ProviderKind` entry and a branch in
  `ProviderFactory.create`, and unit-test the request body and stream parsing.
* **A command**: add a type to `Command`, parse it in `CommandParser`, describe it in
  `Prompt.SYSTEM`, decide what the gate does with it (`SafetyGate`, `Planner.resolve`), execute
  it in `AndroidDevice.perform`, and test parsing, gating and planning.
* **A gate rule**: add it to `SafetyGate` with a test in `SafetyGateTest` that shows both the
  case it catches and a similar case it must not catch. Rules may tighten freely; loosening one
  needs a reason in the change description.
* **A judge**: implement `Judge`; keep the ask-only contract (return null when unsure) and test it
  through the planner as `RiskCheckTest` does.

## Known limitations

* Accuracy with real models is not measured yet; a fixed task set per model is the next step.
* The risky-word list covers English, eleven Indian languages and a few words of five other
  languages; other languages rely on the optional Jev check.
* `open "Settings"` matches the app's visible name, which is translated on phones set to other
  languages.
* Coordinate taps assume the screenshot and screen share a scale; element taps are preferred.
* Android 13+ asks sideloading users to allow restricted settings; Android 17.2's Advanced
  Protection mode blocks apps like Glider from the Accessibility API.

Credits: the planner prompt's structure and the safety gate's design follow
[Freefall](https://github.com/walidboulanouar/freefall) (MIT); see `NOTICE`.
