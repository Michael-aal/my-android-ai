# My Android AI — implementation roadmap

This roadmap separates features that can be implemented in the app from capabilities Android cannot guarantee on every device.

## Current delivery status

- Native Kotlin application and two distribution flavors exist.
- Voice input uses Android's speech-recognition activity; this is not an always-on wake-word engine.
- Text-to-speech is connected.
- The full-control flavor has an opt-in Accessibility Service with a visible user-commanded overlay.
- AI requests now try the selected provider first, then other providers with saved keys. A successful fallback becomes the preferred provider.
- No claim is made that all planned features are complete or device-verified.

## Phase 1 — reliable assistant foundation

- [x] Try configured AI providers in a deterministic fallback order.
- [x] Avoid requiring a key for the selected provider when another provider is configured.
- [ ] Add unit tests around provider ordering and failure handling using an injectable HTTP transport.
- [ ] Add a typed action-plan schema; never execute arbitrary model-generated code or raw accessibility actions.
- [ ] Add explicit user confirmation for message sending, purchases, account changes, and other consequential actions.
- [ ] Add action result verification and cancellation.

## Phase 2 — reminders and memory

- [ ] Local persistent reminder store with edit, complete, snooze, and delete.
- [ ] Schedule notifications using Android-supported scheduling APIs; handle reboot and permission denial.
- [ ] Surface overdue reminders on the next app launch.
- [ ] User-controlled memory records with view, edit, export, and delete.
- [ ] Keep sensitive data out of model prompts unless the user deliberately supplies it.

## Phase 3 — task planning and app workflows

- [ ] Convert natural-language requests into structured, reviewable task plans.
- [ ] Execute one permitted step at a time and verify the result.
- [ ] Add explicit app-specific adapters only where Android APIs and app policies allow.
- [ ] WhatsApp contact lookup and chat navigation must rely on user-visible app interaction or supported Android intents; do not scrape private databases or bypass app security.
- [ ] Compose messages for review; require the user to approve sending.

## Phase 4 — voice and floating assistant

- [ ] Improve short-lived speech capture and conversational follow-ups.
- [ ] Add a user-controlled floating character/bubble with clear listening state.
- [ ] Evaluate a wake-word approach that follows Android background microphone rules and device battery limits.
- [ ] Do not silently record or continuously monitor audio.
- [ ] Provide a visible stop/pause control and microphone privacy indicator.

## Phase 5 — reliability and release

- [ ] Add unit and integration tests for routing, reminders, planning, and permission boundaries.
- [ ] Build safe and full-control variants in CI and publish clearly labelled artifacts.
- [ ] Verify Android 8+ compatibility and current target-SDK behavior.
- [ ] Test on physical devices, including Samsung devices, battery saver, reboot, denied permissions, and offline conditions.
- [ ] Document known limitations and data handling before distributing builds.

## Platform boundaries

Android does not grant unrestricted control of every app. Accessibility access is powerful and must remain opt-in, visible, and user-directed. Authentication screens, secure fields, payment flows, and protected app data may be inaccessible by design. Background microphone use and exact alarm delivery depend on Android version, permissions, battery policy, and device manufacturer. The app must degrade gracefully rather than promise guaranteed automation.
