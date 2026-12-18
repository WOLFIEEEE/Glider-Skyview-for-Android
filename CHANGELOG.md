# Changelog

What changed in each release of Glider. The newest is first.

## 0.2.0 — 2026-12-18

### New

- **People and calls.** Say "call Mummy", "Papa ko video call karo" or "message Rahul I'm home":
  Glider finds the person in your contacts (in English or any Indian script, by a nickname you
  gave, or by a name that sounds alike), asks which one when several fit, and never guesses.
  Choose normal phone calls or WhatsApp calls; video calls go through WhatsApp; messages through
  WhatsApp or SMS. Every call still asks first.
- **Apps Glider may use.** Limit Glider to the apps you tick (say YouTube, WhatsApp and Phone).
  It will not open or touch anything else, and the AI is told the list.
- **Show on screen.** Hide the bubble, Android's accessibility button, or both.
- **"Hey Glider" (optional).** Start Glider by saying its name. A small speech model (English
  India or Hindi) listens on the phone only, with a notification showing the whole time; it
  pauses with the screen off or locked and during calls. You can rename it and teach it your voice.
- **For families.** Big Call and Video buttons for your people on the home screen, "Wait longer
  when I pause" for slow speakers, and a PIN lock that keeps the settings as a helper left them.
- **Marwari.** A language choice that listens and speaks through Hindi and tells the AI the
  words are Marwari; Marwari requests like "बेटा ने फोन लगा दयो" run instantly.
- **Phrasebook.** Record how someone says a request and write what they mean; Glider then does
  exactly that, without the AI guessing. Their words also help the AI. A Marwari starter list
  (87 words, 23 everyday requests) to check and correct, sharing and import.
- **Hearing better.** Glider checks five recognizer guesses against the phrasebook and, on
  Android 13+, tells the recognizer which phrases and names to expect. A near match is asked
  about in the person's own words ("आपका मतलब है: …?") and a yes is learned. Spoken sentences the
  phrasebook did not know wait in a "Sentences to teach" list.
- **Phone controls without the AI.** Volume, torch, brightness, the time and the date, in under
  a second and without internet, in English, Hindi or through the phrasebook. The time is said
  the Hindi way (सवा, साढ़े, पौने) for Hindi and Marwari speakers.

### Changed

- Refusals and failures are said in plain words, and calls, messages and phone controls appear
  as plain steps in the task history.
- The release APK is 18 MB: it now includes the "Hey Glider" speech engine (the speech models
  themselves are downloaded only when you turn it on).

## 0.1.0 — 2026-12-18

The first release: Glider sees the screen through Android's accessibility service and taps,
types and scrolls with the AI model you choose (Anthropic, OpenAI, Gemini, OpenRouter, your own
server, or Gemma 4 on the phone in beta). It asks before messages and calls, never pays,
deletes or does anything adult, talks back, asks when something is unclear, understands
Indian languages, and keeps your task history on the phone only.
