# Security

Glider can see the screen and act on a phone, so security problems in it can hurt people. Thank
you for reporting them responsibly.

## Reporting a vulnerability

Please report privately through GitHub: open this repository's **Security** tab and choose
**Report a vulnerability**. Do not open a public issue for a vulnerability. Include what you did,
what happened, the Android version and device, Glider's version, and the model provider if it
matters. Leave out API keys and personal data, and blur screenshots.

Serious problems are fixed before they are discussed in public.

## What counts

Especially welcome:

* anything that gets Glider to act without the user asking, for example text on a web page, in a
  message or in a notification that makes it send, call, pay, delete or open something;
* a way around the safety gate's refusals (payments, banking apps, deleting, adult content,
  protected settings) or its asks (passwords, accounts, permissions, installs);
* a message or call that runs without asking although the user's own words did not ask for it;
* screen data, API keys or task history leaving the phone in a way the README's privacy table does
  not describe;
* another app making Glider listen, or using Glider's components (its assistant entry, its
  accessibility service, its activities);
* problems in how API keys are stored or sent.

Out of scope: problems that need a rooted phone or an attacker who already controls the phone,
the behavior of the AI providers themselves, and social engineering of the user.

## Supported versions

Only the latest release gets security fixes while Glider is in alpha.
