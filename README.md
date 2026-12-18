# Glider

[![ci](https://github.com/WOLFIEEEE/Glider-Skyview-for-Android/actions/workflows/ci.yml/badge.svg)](https://github.com/WOLFIEEEE/Glider-Skyview-for-Android/actions/workflows/ci.yml)
[![Latest release](https://img.shields.io/github/v/release/WOLFIEEEE/Glider-Skyview-for-Android?label=download&sort=semver)](https://github.com/WOLFIEEEE/Glider-Skyview-for-Android/releases/latest)
[![License: Apache 2.0](https://img.shields.io/badge/license-Apache%202.0-blue.svg)](LICENSE)

**Tell your Android phone what to do.** Glider looks at the screen and taps, types and scrolls
for you, using the AI model you choose with your own API key.

> **Status: early alpha (0.1).** It works end to end on test devices, but its accuracy with real
> models has not been measured yet. Expect rough edges, and watch what it does.

Glider is open source (Apache 2.0) and is **not on Google Play**: Play's rules do not allow apps
that use Android's accessibility features to act on their own, which is exactly what Glider does.
You install it from this repository's releases instead.

**[Download Glider (APK)](https://github.com/WOLFIEEEE/Glider-Skyview-for-Android/releases/latest/download/glider.apk)** · Android 11 or later ·
[all versions](https://github.com/WOLFIEEEE/Glider-Skyview-for-Android/releases) · [what's new](CHANGELOG.md) · [how to install](#install)

| | | | |
|:-:|:-:|:-:|:-:|
| <img src="docs/screenshots/home.png" width="200" alt="Home: a task box, suggestions and recent tasks"> | <img src="docs/screenshots/listening.png" width="200" alt="The listening screen: a glowing circle that follows your voice"> | <img src="docs/screenshots/working.png" width="200" alt="The working pill at the top of the screen, with Stop"> | <img src="docs/screenshots/confirm.png" width="200" alt="A confirmation sheet: Call Rahul Sharma?"> |
| Say or type a task | It listens | It works, you can stop it | It asks before risky steps |
| <img src="docs/screenshots/question.png" width="200" alt="Glider asking which search term to use"> | <img src="docs/screenshots/steps.png" width="200" alt="Every step of a task in plain words"> | <img src="docs/screenshots/settings-safety.png" width="200" alt="Safety settings: asks for messages and calls, what is always asked, what is never done"> | <img src="docs/screenshots/voice-and-shortcuts.png" width="200" alt="Voice and shortcut settings"> |
| It asks when unclear | Every step, in plain words | Your safety choices | Its voice and shortcuts |
| <img src="docs/screenshots/your-people.png" width="200" alt="Big Call and Video buttons for your people on the home screen"> | <img src="docs/screenshots/people-and-calls.png" width="200" alt="People and calls: contacts, phone or WhatsApp calls, messages"> | <img src="docs/screenshots/phrasebook.png" width="200" alt="Phrasebook: a Marwari sentence understood as Play bhajans on YouTube"> | <img src="docs/screenshots/hey-glider.png" width="200" alt="Hey Glider: listen for its name on the phone"> |
| Big buttons for your people | Calls your way | Learns how she speaks | “Hey Glider” |

More in [docs/screenshots](docs/screenshots), including first run and a tablet.

## What it does

* **Works in any app.** Say or type a task from Glider's floating bubble, for example "Turn on
  dark mode", "Open WhatsApp and message Mom I'm on my way" or "Find the cheapest flight to Lisbon
  next Friday".
* **Your model, your key, or none.** Anthropic, OpenAI, Google Gemini, OpenRouter, or your own
  server (Ollama, LM Studio); you pay the provider directly, and Glider has no account and no
  server. Or **On this phone (beta)**: Gemma 4 runs on the phone itself, with no key and no
  internet, for simple tasks.
* **Never pays, never deletes, no adult content.** Glider refuses to pay, buy, order or move
  money, to act inside payment and banking apps, to delete, erase or uninstall anything, and
  anything sexual or explicit.
* **Asks before messages and calls, or not: your choice.** By default it asks before it sends or
  calls. Turn those asks off and it sends and calls without asking, but only when you asked it to.
  Passwords, account changes, permissions and installs always ask.
* **Talks with you.** It answers out loud and, when your request is unclear, asks you a short
  question ("Which John?", "What should the message say?") and listens for the answer.
* **Calls and messages people by name.** "Call Mummy", "Papa ko video call karo", "message Rahul
  I'm home": Glider finds the person in your contacts (in English or Indian scripts, or by a
  nickname you gave), asks which one when several fit, and uses the app you chose: normal calls or
  WhatsApp, video calls on WhatsApp, messages on WhatsApp or SMS.
* **Stays where you put it.** Limit Glider to a few apps (say YouTube, WhatsApp and Phone) and it
  will not open or touch anything else. Hide its bubble and button if you prefer.
* **"Hey Glider" (optional).** Start Glider by saying its name, listened for on the phone only.
* **Made for the whole family.** Big Call and Video buttons for your people, patient listening for
  slow speakers, and a family PIN that keeps the settings as a helper left them.
* **Learns how someone speaks.** A phrasebook of their own requests and words (with a Marwari
  starter list) that Glider runs exactly, and that grows as they use it.
* **Phone controls in under a second.** Volume, torch, brightness, the time and the date, without
  the AI and without internet.
* **You stay in control.** Tap **Stop**, press **Volume Down twice**, or just touch the screen.
* **Private by design.** Nothing is sent when no task runs. Password fields are never read.
  No analytics, no tracking.
* **Fast.** It taps while the model is still writing, skips the model for simple commands, and
  checks whether the task is done alongside each step.

## How it works

Each step, Glider takes a screenshot and reads the list of buttons and fields on screen, sends
them with your task to your model, and carries out the commands the model writes back, one line
at a time (`tap #4`, `type #2 "hello"`, `scroll down`, `open "WhatsApp"`). Every command passes a
safety gate before it runs. The design, inspired by the open-source desktop agent
[Freefall](https://github.com/walidboulanouar/freefall), is described in
[ARCHITECTURE.md](ARCHITECTURE.md).

## Install

Requires Android 11 or later on a 64-bit phone (almost every phone since 2019).

1. Download **[glider.apk](https://github.com/WOLFIEEEE/Glider-Skyview-for-Android/releases/latest/download/glider.apk)** (always the newest
   version), or a specific `glider-<version>.apk` from the [Releases](https://github.com/WOLFIEEEE/Glider-Skyview-for-Android/releases) page.
2. Optional, recommended: check that it is the real APK. The `.sha256` file next to it has its
   checksum, and the signing certificate's SHA-256 is:
   ```
   45:9F:88:2E:48:1F:5D:C8:03:B4:54:19:A2:F5:87:54:5E:88:35:6B:04:52:18:4F:4E:75:D6:A8:4C:B8:54:5C
   ```
   [AppVerifier](https://github.com/soupslurpr/AppVerifier) can compare it for you, and
   [Obtainium](https://github.com/ImranR98/Obtainium) can install updates from the releases page.
3. Open the APK and allow your browser or file manager to install it.
4. Open Glider and tap **Open Accessibility settings**, then turn on **Glider agent**.
   On Android 13 and later, Android first blocks this for apps installed outside the Play Store:
   open **App info** for Glider (Glider has a button for it), tap **⋮**, choose **Allow restricted
   settings**, and try again.
5. Optional: allow the microphone to talk to Glider.

On phones with Android 17.2's **Advanced Protection** mode turned on, Android blocks apps like
Glider from the accessibility features it needs.

### If Play Protect blocks the install

In India and some other countries, Google Play Protect blocks installing any app that uses an
accessibility service when the APK comes from a browser, file manager or messaging app, with no
"install anyway" button. It is not a problem with the APK. Two ways to install it on your phone:

* **From a computer with adb** (Play Protect stays on): on the phone, tap **Build number** 7 times
  in Settings › About phone, turn on **Developer options › USB debugging**, connect it by USB and
  allow the computer. Then, with the APK downloaded on the computer:
  ```
  adb install glider.apk
  ```
* **On the phone only:** Play Store › your picture › **Play Protect** › ⚙ › turn off **Scan apps with
  Play Protect**, install the APK, then **turn the scan back on** straight away. Glider stays
  installed.

From 2027, Google also requires apps installed outside the Play Store to come from developers
registered with it, or to be installed with adb or Android's slower "advanced flow".

## Set up a model

Glider does not include any model or key. You add your own key in the app, under
**Choose a model**:

| Provider | Get a key from | Default model |
|---|---|---|
| Anthropic | the Anthropic (Claude) Console | `claude-haiku-5-5` |
| OpenAI | the OpenAI platform | `gpt-6-luna` |
| Google Gemini | Google AI Studio | `gemini-3.1-flash-lite` |
| OpenRouter | openrouter.ai (one key, many models) | `anthropic/claude-haiku-5.5` |
| Ollama or LM Studio | your own computer, no key | any vision model |
| **On this phone (beta)** | nothing: no key, no internet | Gemma 4 E2B (or E4B) |

* Your key is encrypted on your phone with a key held by Android's Keystore. It is sent only to
  the provider it belongs to, and never over plain `http://` except to a server on your own
  network.
* The defaults are fast models, because a task takes several model calls. You can pick a bigger
  model (for example `claude-opus-5-5`) in the same screen.
* Before the first task, Glider shows exactly what it will send and to whom, and asks you to agree.
* **Demo** needs no key and no network: it opens Settings and scrolls, to check that Glider can see
  and act on your phone.

### On this phone (beta)

Glider can run Google's Gemma 4 on the phone itself: no key, no account, no internet, and nothing
about your task leaves the phone. It is a small model, so it is for **simple tasks** (open an app,
change a setting, play something, a short message) and is slower and less reliable than a cloud
model. Choose **On this phone (beta)** in Settings › Model, then:

* **Pick a model.** *Gemma 4 E2B* (2.5 GB download, runs well with 8 GB of memory) is faster and
  recommended; *Gemma 4 E4B* (3.5 GB, 12 GB of memory) is smarter and about twice as slow.
* **Check the phone.** Glider shows your phone's memory, free storage and whether it is 64-bit, and
  warns when a model will probably be too slow or not run at all. You can still download it.
* **Download it, on Wi-Fi only.** The model comes from Google's
  [litert-community](https://huggingface.co/litert-community) on Hugging Face (Apache 2.0), through
  Android's download manager, which waits for Wi-Fi with working internet and survives Glider
  closing. Each model is pinned to one published version and checked against its SHA-256 before
  Glider uses it. It is stored where only Glider can read it, and is removed with Glider.
* **Test speed** loads the model and times a short reply (the first load can take a minute or more). Glider uses the graphics chip when it
  can and falls back to the processor. On a 2026 flagship, Google measures Gemma 4 E2B at about
  3,800 tokens/s reading and 52 tokens/s writing on the graphics chip, which is roughly 2 to 3
  seconds per step; mid-range phones are several times slower.
* While it works the model needs about 0.7 GB (graphics chip) to 1.7 GB (processor) of memory, and
  it uses battery. It unloads after three minutes without use. **Delete** frees the space.

## Using Glider

* The first time you open Glider, three short steps turn it on, pick your model and key, and show
  what leaves your phone.
* **Tap the bubble** (the paper plane at the edge of the screen) in any app, type a task and press
  **Enter** or the arrow. **Hold the bubble** to speak instead. You can drag the bubble up and down.
  Glider's own screens have the same task box, with suggestions.
* **Talk without touching the screen.** Hold **Volume Up** for half a second (or choose *press
  Volume Up twice*). The screen dims, a glowing circle in the middle shows Glider is listening and
  grows with your voice, your words appear as you speak, and the task starts when you stop. A short
  press still changes the volume. This works while the screen is on and unlocked, and not during
  calls or while a task runs. Other ways to start listening, under **Settings › Voice and
  shortcuts**:
  * Android's **accessibility shortcut** (hold both volume keys for 3 seconds) or the
    **accessibility button**, once you assign them to Glider agent in Android's settings;
  * the **assistant gesture** (hold Power on phones set up for it, swipe up from a bottom corner,
    or hold Home), once you make Glider your digital assistant app in Android's default apps. This
    replaces Google Assistant or Gemini for those gestures.
  * Double-pressing **Power** is not possible: Android keeps it for the camera or wallet.
* While it works, a dark pill at the top shows the step it is on, what it is doing and anything it
  says to you, with **Stop**.
* When a step needs your OK, a sheet slides up from the bottom: which app, what Glider is about
  to do (for a message, the text it typed), why it asks, and a button named for the action
  (**Send**, **Continue**…) next to **Stop task**. Stop task, or no answer in 30 seconds, stops the
  task.
* When something is unclear, Glider asks you a question: it says it (if it is talking back), shows
  it on the listening screen, and listens; you can also type the answer, or stop the task. Your
  answer counts like the task itself.
* **Glider's voice** (Settings › Voice and shortcuts): it talks back when you spoke to it (the
  default), always, or never, at the speed you choose. It uses your phone's own text-to-speech and
  picks a voice for the language of each reply; music gets quieter while it speaks, and it stays
  silent during calls.
* **Language you speak** (same screen): the phone's language, or English (India), Hindi, Bengali,
  Marathi, Telugu, Tamil, Gujarati, Kannada, Malayalam, Punjabi, Odia or Urdu, even when the phone
  itself is set to English. See [Indian languages](#indian-languages).
* **To stop:** tap **Stop**, press **Volume Down twice**, or touch the screen.
* When a task ends, a short message says how it went, with **View steps**. Glider keeps your last
  30 tasks **on this phone only**, each with every step in plain words, how long it took and a log
  for developers. You can run a task again, share its steps, or clear them all under
  **Settings › What leaves your phone**. Text typed into password fields is never kept.

## Indian languages

You can speak, type and get answers in Hindi, Bengali, Marathi, Telugu, Tamil, Gujarati, Kannada,
Malayalam, Punjabi, Odia and Urdu, in their own scripts or in English letters, and mixed with
English ("WhatsApp kholo", "अम्मा को मैसेज भेजो").

* **Pick the language you speak** in Settings › Voice and shortcuts. Glider then asks your phone's
  speech recognizer for that language, answers in it, and reads its answers with a voice for it.
  Google's speech recognizer and Google's text-to-speech cover all of these; on some phones
  Android asks you to download a language once (Settings › System › Languages › Speech, or the
  Google app). Glider adds no service of its own: listening and speaking stay with your phone.
* **The models understand them.** The cloud models (Claude, GPT, Gemini) read tasks and screens in
  these languages. The on-phone Gemma 4 model handles them for simple tasks, less reliably.
* **The safety rules work in them.** Buttons that pay, buy, order or delete are refused when their
  label is in any of these languages (भुगतान करें, পেমেন্ট করুন, చెల్లించండి, பணம் செலுத்து, ...), and
  Send and Call buttons ask first, as in English. "Message mummy" counts as asking for a message in
  these languages too (मेसेज भेजो, সন্দেশ পাঠাও, அனுப்பு, "message pathva"...), so the optional
  no-confirm setting applies to your own words only, as before.
* **Opening an app is instant** in Hindi too: "YouTube kholo" or "YouTube खोलो" opens it without
  asking the model.

**Marwari.** No phone's speech recognizer or voice knows Marwari yet, so choose **मारवाड़ी
Marwari** in Language you speak: Glider listens with Hindi, which writes Marwari down well,
tells the AI that the words are Marwari (म्हने, थे, कोनी, कठे, लगा दयो…), and answers in simple
Hindi with familiar Marwari words, spoken by a Hindi voice. Marwari requests like "बेटा ने फोन
लगा दयो" or "YouTube खोल दयो" run instantly, and "सा" and "हुकम" after a name ("पापा सा") are
understood as respect. Turning on **Wait longer when I pause** and adding **Names you use** (बीनणी,
बाईसा, बेटा) help most.

### Phrasebook: teach Glider how someone speaks

Settings › **Phrasebook** lets a family member teach Glider one person's way of speaking, in any
language (choosing Marwari adds a Marwari starter list of 87 words and 23 everyday requests).

* **Her requests**: tap **Add a request**, then **Record her** saying it the way she always does.
  Glider keeps what the phone's recognizer wrote down from her voice (never the sound), so it
  learns her accent and the recognizer's mistakes too. Record two or three ways she says it, then
  write what she means, the way you would ask Glider ("Call beta", "Play bhajans on YouTube").
  When she says it again, Glider runs exactly that, without the AI guessing, and still asks before
  calls and messages.
* **Her words**: "कोनी" = नहीं, "छोरो" = बेटा, "बीनणी" = बहू. They help the AI read everything
  else she says, and quick requests use them too ("छोरो ने फोन लगा दयो" calls beta).
* **Try a sentence**: say or type something she would say and see how Glider will understand it.
* **Check the starter list**: entries marked *Check* come from Glider's list; Marwari differs
  from town to town, so fix or delete what she says differently. Saving an entry marks it checked.
* **Share as text / Import**: keep a copy, or set it up on your phone and import it on hers.

Matching is forgiving: the recognizer may write "भजन सुना दियो" for "भजन सुणा दयो", or split a
word in two, and it still matches; a sentence that is not close enough to a saved request goes to
the AI, with her relevant words attached.

**It gets better as she uses it:**

* **Glider hears her better.** It asks the phone's recognizer for up to five guesses of what she
  said and checks all of them against her phrasebook; on Android 13 and later it also tells the
  recognizer which phrases and family names to expect.
* **"आपका मतलब है: …?"** When something she says is close to a saved request but not close
  enough, Glider reads her own phrase back and asks. A "हाँ", "जी" or "हुकम" runs it and saves
  her new wording, so it matches straight away next time; "ना" or "कोनी" leaves it to the AI.
* **Sentences to teach.** Spoken sentences the phrasebook did not know are kept on the phone,
  counted, with what Glider did. In the Phrasebook, tap **Teach** to turn one into a request (it
  joins an existing request when the meaning is the same), or **Dismiss** it.

### Phone controls without the AI

"Volume up/down", "torch on/off", "brightness up/down" (once you allow **Brightness by voice** in
Voice and shortcuts), "what time is it" and "what's the date" are done by Glider itself, in under
a second and without internet, in English, Hindi ("आवाज़ कम करो", "टॉर्च जला दो", "कितने बजे हैं")
or through the phrasebook. The time is said the way people say it: "अभी शाम के पौने चार बजे
हैं।"

## For families and older users

Glider can be set up by a son, daughter or carer for someone who finds phones hard.

* **People and calls** (Settings): allow contacts, choose **normal phone call** or **WhatsApp
  call** for calls (video calls use WhatsApp), and **WhatsApp**, **SMS** or "let Glider choose" for
  messages. Glider reads contacts only to find who you mean and keeps no copy. "Call Mummy" with
  two Mummies asks *"Mummy Jio or Mummy Office?"* in your language; a name it cannot find, it says
  so rather than guessing.
* **Names you use**: tie "beta", "बेटा" or "doctor sahab" to a contact. These people also get large
  **Call** and **Video** buttons on Glider's home screen.
* **Apps Glider may use**: *All apps*, or only the ones you tick. Glider will not open or act in any
  other app (going back and home always work), and the AI is told the list, so it says when a task
  needs an app you have not allowed.
* **Show on screen**: hide the bubble, Android's accessibility button, or both. Glider then starts
  from Volume Up, the assistant gesture, "Hey Glider" or its app.
* **Wait longer when I pause** (Voice and shortcuts): gives slow or thoughtful speakers more time
  before Glider decides they have finished.
* **Family lock**: a 4–8 digit PIN guards Glider's settings. Tasks, talking and the people buttons
  keep working. Removing Glider's data is the only way to reset a forgotten PIN.

### "Hey Glider"

Off by default. Turn it on in Settings › "Hey Glider":

1. Choose the language you will say the name in: **English (India)** (37 MB) or **Hindi** (44 MB).
   The small speech model (Vosk, Apache 2.0) is downloaded once from alphacephei.com and checked
   against its published SHA-256.
2. Optionally change the name ("Jarvis", "सखी"…), then **Record** yourself saying "Hey Glider"
   three times so it learns how you say it, and **Try it**.
3. Switch on **Listen for "Hey Glider"**.

It listens for the name only, on the phone: the recognizer cannot write down anything else, no
audio is kept, and nothing is sent anywhere. While it is on, a notification shows and Android
shows its microphone dot. It pauses with the screen off or locked, during calls, and while Glider
itself listens, talks or works; after a restart, open Glider once to turn it back on. It uses
some battery while the screen is on, and it is less sharp than "Hey Google" or Alexa, which use a
special low-power chip that only built-in assistants may use.

## Privacy: what leaves your phone

| Sent to | What | When |
|---|---|---|
| The model you chose | screenshots, the labels of on-screen controls (never password values), your task and the steps so far | while a task runs |
| Jev, only if you turn it on | the same as text only, never screenshots | while a task runs |
| Your phone's speech recognizer | your voice | only while Glider is listening (the glowing circle, or the mic button) |
| Your phone's text-to-speech | Glider's replies, to read them aloud | only while a task talks back |
| Hugging Face (`huggingface.co` and its download servers) | a request for the model file; nothing about you or your tasks | only when you download an on-phone model |
| Nobody (On this phone model) | your tasks and screens stay on the phone | always, with that model |
| The model you chose | the names of up to three contacts that fit a name you said, so it can ask which one | only when a call or message fits several people |
| Nobody (contacts) | your contacts are read on the phone to find who you mean; no copy is kept | only for a call or message by name |
| The model you chose | phrasebook entries that fit the task (her words and requests, as text) | while a task runs, if you made a phrasebook |
| Nobody (kept on your phone) | spoken sentences the phrasebook did not know, for you to teach | until you teach, dismiss or clear them |
| alphacephei.com | a request for the "Hey Glider" speech model; nothing about you | only when you download it |
| Nobody ("Hey Glider") | listening for the name happens on the phone; nothing is recorded or sent | while "Hey Glider" is on |
| Nobody (kept on your phone) | your last 30 tasks and their steps | until you clear them or uninstall |
| Anyone | anything | never, when no task runs |

Apps that block screenshots, like most banking apps, appear black to Glider. There is no Glider
server, telemetry, analytics or crash reporting.

## Safety

The model is told to be careful, but the rules are enforced in code, whatever the model writes:

* **Always refused, whatever the settings:** paying, buying, ordering, subscribing, moving money;
  any action inside payment and banking apps (opening one is fine); deleting, erasing,
  uninstalling, clearing chats or data, deactivating accounts; anything sexual or explicit (tasks,
  answers, typed text, links and buttons); acting on Glider's own controls or on protected system
  settings (accessibility, developer options, device admin, unknown sources, factory reset,
  Glider itself); unusual link types. Glider also never asks you for a password, PIN, one-time
  code or card number.
* **Asks first, unless you turn that ask off** (Settings › Safety): sending messages and posts
  (Send buttons, the keyboard's Enter key in a chat, typed line breaks), and calls and video calls.
  With an ask off, Glider sends or calls **only when your own words asked for it**, in the task or
  in an answer to its question; a message or call suggested by something on screen still asks.
  This is what stops a web page or a chat message from making Glider send things for you.
* **Always asks first:** typing into password fields, signing out or changing a password,
  permission dialogs and terms, installing or updating apps, blocking, reporting or leaving.
* Phone numbers open in the dialer only; you press call yourself.
* The word lists cover English; Hindi, Bengali, Marathi, Telugu, Tamil, Gujarati, Kannada,
  Malayalam, Punjabi, Odia and Urdu; and some words of Spanish, Portuguese, French, German and
  Indonesian. With Jev or the fast model as checker, buttons in any language are checked too.

Details: [ARCHITECTURE.md, Safety model](ARCHITECTURE.md#safety-model).

## Fast checker: Jev (optional)

Under **Fast checker**, Glider can use [Jev](https://openrouter.ai/docs/guides/community/jev),
TypeSafe's decision model, through OpenRouter or TypeSafe. Jev answers yes/no questions in about
0.2–0.5 s. Glider uses it to check whether the task is done, and to look at taps on buttons its
word list does not recognize, in any language, adding an ask when they look like send, delete, pay
and so on. It can only add asks, never remove them, and it receives text only, never screenshots.
Its accuracy on phone tasks has not been measured yet.

## Build from source

You need JDK 17 or later and the Android SDK with platform 37 (Android Studio provides both).

```
git clone https://github.com/WOLFIEEEE/Glider-Skyview-for-Android.git
cd Glider-Skyview-for-Android
./gradlew :core:test            # about 80 unit tests, no phone needed
./gradlew :app:assembleDebug    # app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

On Windows, use `gradlew.bat`. To check a phone or emulator end to end without a key, choose
**Demo** as the model and give Glider the task `selftest` (or `selftest question` to try a
question). Debug builds log each step's model
context and timings: `adb logcat -s Glider GliderTiming`.

## Contributing

Issues and pull requests are welcome; [CONTRIBUTING.md](CONTRIBUTING.md) has the details. Before
opening a pull request:

* run `./gradlew :core:test` and, for device-side changes, the `selftest` task on a phone or
  emulator;
* keep the safety and privacy rules in [CLAUDE.md](CLAUDE.md#rules-that-must-not-be-broken):
  changes to the safety gate, judges, providers or settings need a test that shows the safe
  behavior still holds;
* update [ARCHITECTURE.md](ARCHITECTURE.md) and this README when behavior changes.

If you use Claude Code or another AI assistant, [CLAUDE.md](CLAUDE.md) is written for it.

## Security

Glider controls a phone, so security reports matter. Please report vulnerabilities privately
through GitHub's **Report a vulnerability** button on this repository's Security tab, not in a
public issue. [SECURITY.md](SECURITY.md) says what counts and what to include.

## Releasing (maintainers)

Releases are signed with a key that never enters the repository.

* **Locally:** `app/build.gradle.kts` reads `~/.glider-signing/keystore.properties` (or the file
  that `GLIDER_SIGNING_PROPERTIES` names) with `storeFile`, `storePassword`, `keyAlias` and
  `keyPassword`. `./gradlew :app:assembleRelease` then builds a signed, shrunk APK (about 18 MB,
  most of it the on-phone engines for Gemma and "Hey Glider").
  Without a key it stops with instructions. Keep
  `app/build/outputs/mapping/release/mapping.txt` for each published version.
* **On GitHub:** [`release.yml`](.github/workflows/release.yml) publishes a release when you push
  a tag like `v0.2.0`, or when you run it from **Actions › release › Run workflow** with a version
  (it creates the tag). It runs the tests, builds the signed APK with a version code from the
  version (`0.2.0` → 200; Android only installs higher codes), checks that the APK carries the
  release certificate and the right version, and publishes `glider-<version>.apk`, its `.sha256`
  and `glider.apk`, so `releases/latest/download/glider.apk` always gets the newest version. It
  refuses a version that is already released. The release notes start with that version's
  section of [CHANGELOG.md](CHANGELOG.md) ("## 0.2.0 — date"), so add one before tagging. It
  checks the signing secrets first and names the one to fix if a paste went wrong.
* **One-time setup:** add four repository secrets under **Settings › Secrets and variables ›
  Actions**: `GLIDER_KEYSTORE_BASE64` (the keystore file as base64), `GLIDER_KEYSTORE_PASSWORD`,
  `GLIDER_KEY_ALIAS` (`glider`) and `GLIDER_KEY_PASSWORD`; the values are in
  `~/.glider-signing/keystore.properties`. To copy the keystore as base64 in PowerShell:
  ```
  [Convert]::ToBase64String([IO.File]::ReadAllBytes("$env:USERPROFILE\.glider-signing\glider-release.jks")) | Set-Clipboard
  ```
* **Keep the key backed up.** Android installs updates only when they are signed with the same
  key. Forks must use their own key, so their certificate fingerprint differs from the one above.

## Status and roadmap

Verified on an Android 11 emulator, on small, normal and tablet screen sizes, in landscape and
with large text: first run, a question answered by typing, Glider's voice starting, every
shortcut (hold and double-press Volume Up, the accessibility shortcut and button, the assistant
gesture) and the listening screen up to speech recognition, the bubble and prompt, reading the
screen, opening apps, tapping, typing, scrolling, going back, the confirmation sheet, the done
check, task history, and stopping with Stop and by touch, in debug and shrunk release builds.
Also verified there: phone calls to contacts by name and nickname (with the call ask), the
allowed-apps limit, hiding the bubble, the phrasebook (starter list, editing, teaching, matching),
phone controls (volume, torch) and the time, the "Hey Glider" model download, listening service
and its pause with the screen off, and Gemma 4 E2B loading and answering on the processor.

Not yet verified: real model and Jev calls, speech in a real voice (the phrasebook's guesses and
"did you mean", "Hey Glider" waking), WhatsApp calls and messages, brightness, Volume Down, and
many real phones.

Next: measuring accuracy on a fixed set of phone tasks per model; a scam guard for one-time
codes and money requests; offering to call a helper when Glider gets stuck; daily routines and
reminders; translated app names; a private mode that reads one app only.

## License

Apache License 2.0; see [LICENSE](LICENSE) and [NOTICE](NOTICE). Glider's planner prompt and
safety gate design follow [Freefall](https://github.com/walidboulanouar/freefall) (MIT).
