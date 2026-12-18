## What this changes

<!-- What the user notices, and why. -->

## Checked

- [ ] `./gradlew :core:test` passes, with a test for each behavior change in `core/`
- [ ] `./gradlew :app:assembleDebug` builds without new warnings
- [ ] On a device or emulator with Demo: `selftest` (and `selftest question` / `selftest realistic` where it applies)
- [ ] Visual changes: small phone, tablet, landscape and large text
- [ ] README.md and ARCHITECTURE.md still describe what Glider does

Not checked (for example real model calls):

## Safety and privacy

- [ ] Every acting command still goes through `SafetyGate.check`
- [ ] No refusal can be lifted by a setting, a judge or a model reply; only message and call asks can be turned off, within the user's own words
- [ ] No new place where screen data, task history or API keys can go
