# My Android AI — implementation roadmap

This roadmap records what is implemented, what remains, and what Android cannot guarantee.

## Delivered in the current implementation

- [x] Native Kotlin app with separate safe and full-control build flavors.
- [x] Gemini, Groq, and OpenRouter provider fallback across saved keys.
- [x] Short-lived speech recognition and spoken responses.
- [x] Draggable floating robot assistant with a lightweight blink animation in the full-control flavor.
- [x] Opt-in once-per-day greeting notification on first device unlock.
- [x] Explicit local memory: save, list, search, forget, and clear.
- [x] Bounded local AI conversation history with a separate opt-in provider-sharing setting and clear-history control.
- [x] Local reminders: relative minute/hour delays, daily/weekly repeats, list, cancel, notification delivery, and reboot rescheduling.
- [x] Typed, allowlisted task plans from direct commands or AI-generated JSON.
- [x] Preview before execution and one explicitly confirmed step at a time.
- [x] WhatsApp text drafting through Android's share intent; user chooses recipient and sends manually.
- [x] Off-by-default WhatsApp autonomy/API/approved-context preference controls and text-only private-thinking reply prompt contract.
- [x] Second confirmation before Accessibility taps on sensitive labels such as Send, Pay, Transfer, Delete, Buy, and Submit.
- [x] CI compiles safe and full-control variants, runs JVM unit tests, and runs Android lint.

## Remaining work before calling the app release-ready

- [x] Add opt-in WhatsApp notification listener bridge, exact-name contact/group allowlists, notification RemoteInput replies, local intent fallback, optional API drafting, encrypted local per-chat context, and a master pause check. Limitations: only visible notification previews with a WhatsApp Reply action are supported; group metadata varies by device.

- [ ] Physical Samsung device validation for install, WhatsApp notification access/RemoteInput reply behavior, contact/group notification metadata, master OFF pause, text-only output, unlock greeting, reminder delivery, reboot recovery, voice capture, overlay positioning, and Accessibility actions.
- [x] Add locally animated space background with moving light trails; pause animation while the app is backgrounded.\n- [ ] Add reminder edit, snooze, completion, and overdue-reminder summary on app launch.
- [ ] Add memory edit/export. Saved-memory provider sharing is separately opt-in and remains disabled by default.
- [ ] Add injectable HTTP transport tests for AI provider fallback and retry behavior.
- [ ] Add device-level checks for conversation-history persistence, clear-history behavior, and provider payload consent.
- [ ] Improve post-action verification for cross-app actions; Android may not expose enough state to verify every result.
- [ ] Add optional calendar-time reminders and time-zone/DST tests.
- [ ] Evaluate a wake-word design only if it can run transparently with Android's foreground microphone rules, a visible stop control, and acceptable battery use.

## Saved WhatsApp targets

- [x] Add local saved-label storage for owner-selected contacts and groups.
- [x] Add commands to save, list, open, and remove saved conversation labels.
- [x] Add a WhatsApp conversation directory UI with manual contact/group entry, explicit phone-contact name import, open, remove, and per-target AI approval/revocation actions.
- [x] Add a bounded, local multi-chat review queue with multi-select contacts/groups, per-target status, task objective, and pause/resume controls; sending remains owner-confirmed.
- [x] Harden WhatsApp send confirmation by rechecking the exact focused composer text and a SHA-256 fingerprint of the active conversation screen, requiring one unique visible Send control, and clearing staged replies before a new chat-navigation attempt.
- [x] Resolve the foreground application window separately from the soft-keyboard window so keyboard focus does not masquerade as the active app.
- [x] Make multi-chat queue creation all-or-nothing when the 50-task capacity would otherwise truncate a selected batch.
- [ ] Validate saved-target search and selection against real WhatsApp UI on target devices.
- [x] Import phone contact display names only after explicit permission; do not treat imported contacts as proof of WhatsApp account membership.

## WhatsApp UI control — implementation status

- [x] Add explicit full-control commands to open an exact WhatsApp chat, inspect visible screen text, request an AI reply suggestion, and prepare a reply in the verified composer.
- [x] Require a separate explicit confirmation before activating a unique visible Send control; cancellation clears the staged message.
- [x] Avoid notification dependence for this foreground UI workflow.
- [ ] Validate search navigation, accessible chat text, composer identification, and Send control on the target Samsung device and current WhatsApp release.
- [ ] Add UI automation instrumentation tests for WhatsApp version/device variations and recovery when a screen changes mid-task.

## Android and privacy boundaries

- The app does not continuously listen for a wake word. Voice capture is started by the user and uses Android speech recognition.
- The daily greeting is a notification, not automatic app launch or spoken audio. It is opt-in and depends on notification permission.
- The safe flavor does not include Accessibility cross-app control. The full-control flavor requires the user to enable the service manually in Android settings.
- Accessibility cannot bypass authentication, secure fields, protected screens, or another app's security controls.
- Consequential taps require a second confirmation, and WhatsApp drafts still require the user to choose a recipient and press Send.
- Reminders use inexact Android alarms to avoid requiring special exact-alarm access. Battery management can delay delivery.
- Saved memory and reminders remain in app-private local storage. Do not store passwords, API keys, payment credentials, or other secrets as assistant memories.

A passing CI build confirms compilation, unit tests, and lint only. It does not replace physical-device testing or establish Play Protect approval.
