# My Android AI

A native Android assistant built by migrating the reusable intent and assistant logic from the original Python project, [my_ai](https://github.com/Michael-aal/my_ai).

## Current features

- Text commands and speech-to-text from the app screen
- Open common Android apps and URLs
- Google Gemini, Groq, or OpenRouter AI providers with separate user-entered keys encrypted using Android Keystore; requests try the selected provider first, then other providers with saved keys
- Spoken responses through Android Text-to-Speech
- Local memory, bounded conversation history with separate opt-in AI sharing, relative and recurring reminders, and opt-in daily greeting notifications
- Preview-first AI task plans with an explicit confirmation before each step
- WhatsApp message drafts that the user reviews and sends
- Off-by-default WhatsApp autonomy/API/approved-context preference controls and a private-thinking, text-only reply prompt policy
- A separate full-control build with an opt-in Accessibility service for user-requested cross-app actions

## Distribution builds

The project now has two explicit variants:

- **Safe sideload (safeDebug)** — recommended for ordinary use. It does not declare or package the Accessibility service, so it cannot read other apps' screen text, tap their controls, type into other apps, or invoke global Back/Home actions. It can still open apps and websites, handle voice input, and use configured AI.
- **Full control (fullControlDebug)** — optional advanced build with the opt-in Accessibility service. It can expose visible screen text and interact with other apps after the user manually enables the service. Android/Google may show additional security warnings for sideloaded apps with Accessibility capabilities; review the permission carefully and only enable it if you understand the access.

The GitHub Actions workflow compiles and uploads both debug APK variants as a short-lived build artifact. Use the safe APK unless you specifically need the floating cross-app assistant. This is a risk-reduction guide, not a guarantee that Google Play Protect will approve either APK.

See [IMPLEMENTATION_ROADMAP.md](IMPLEMENTATION_ROADMAP.md) for the remaining assistant, reminder, memory, voice, and reliability work. The roadmap distinguishes implemented work from planned work; a successful build and physical-device validation are still required before calling this release-ready.

## Project structure

- app/ — native Android app (Kotlin)
- AssistantCommandRouter.kt — Kotlin command parser
- AssistantAccessibilityService.kt — cross-app assistance implementation, registered only by the full-control variant
- app/src/fullControl/AndroidManifest.xml — Accessibility service declaration for full-control builds
- python-reference/ — source modules copied from the original Python project for migration and comparison
- ANDROID_MIGRATION.md — porting status, boundaries, and build notes

## Build

Open the project in Android Studio, sync Gradle, and run it on an Android device or emulator.

- Safe variant: gradle assembleSafeDebug
- Full-control variant: gradle assembleFullControlDebug

Microphone access is requested only when voice input is used. Cross-app assistance is available only in the full-control variant and requires the device owner to manually enable it in Android Accessibility settings.

## Privacy and security notes

- The service does not log accessibility events in the background. Full-control commands are user-initiated through the visible assistant interface. Taps on labels such as Send, Pay, Transfer, Delete, Buy, Submit, or Confirm require a second “confirm action” command; “cancel action” discards the pending tap.
- AI prompts are sent over HTTPS to the selected provider (Google Gemini, Groq, or OpenRouter) for processing. Review that provider's privacy and retention policies; do not send passwords, financial details, or other sensitive information.
- Provider API keys are entered by the user, encrypted with Android Keystore, stored separately per provider, and are not committed to GitHub or embedded in the APK.
- No API keys, local databases, private memory files, recorded audio, or executable archives are intentionally included.
- A successful build confirms compilation only; it is not a malware verdict or a Play Protect approval.

## Local memory and reminders

The assistant only saves memory when you explicitly ask it to. Available commands:

- `remember I prefer short answers`
- `what do you remember`
- `recall school`
- `forget school`
- `clear memory`

Memory is stored in the app's private local preferences and is not sent to an AI provider unless you enable “Include saved memories in AI requests” in Configure AI. Recent AI conversation history is also stored locally; sharing it is a separate, off-by-default setting. Up to 12 messages (6,000 characters) are included when enabled. Use Clear AI history to erase the local conversation history.

Reminder commands currently support relative intervals:

- `remind me to study in 30 minutes`
- `remind me to call home in 2 hours`
- `remind me every day to study in 30 minutes`
- `remind me every week to revise in 2 hours`
- `list reminders`
- `cancel reminder study`

Reminders are stored locally and rescheduled after device reboot or app replacement. Android's inexact alarm API is used to avoid requiring special exact-alarm access, so delivery can be delayed by battery management. Android 13 and newer also require notification permission. Reminders currently use relative minute/hour delays. Daily and weekly repeats are supported by the explicit recurring commands described below. Calendar-time reminders are not implemented yet.

## Preview-first task plans

The first task planner accepts up to eight explicit steps separated by `then`. It only allows reversible, allowlisted actions: opening an installed app, opening a website, checking time/date/battery, and creating a reminder.

Example:

- `plan open WhatsApp then check battery then remind me to study in 30 minutes`
- `show plan`
- `confirm plan` (executes one step only)
- `next step` (executes the next reviewed step)
- `cancel plan`

Creating a plan never executes it. The user must explicitly confirm, and each following step requires another explicit command. Sending messages, payments, deleting content, tapping arbitrary controls, and typing into other apps are not allowed in plans.

## Optional daily greeting

Say `enable daily greeting` to opt in to one greeting notification on the first phone unlock each day. Say `disable daily greeting` to stop it, or `daily greeting status` to check the setting. It does not open the app automatically, listen through the microphone, or monitor screen contents. Android notification permission is required on Android 13 and newer.

## WhatsApp assistance controls

The WhatsApp Assistant screen exposes a master autonomy preference, an optional external-API preference, and an approved-context learning preference. All are off by default. These are saved preferences only: this build does not yet monitor incoming chats or send autonomous replies. Enabling a switch does not grant access to WhatsApp messages. A future bridge must use a user-visible, platform-compliant path and explicit per-contact/group authorization before autonomous sending is implemented.

WhatsApp responses are text-only. The reply prompt contract instructs the future reply engine to analyze context privately and return only a final plain-text reply (or `NEEDS_OWNER_REVIEW`). The accessibility overlay suppresses TTS while WhatsApp is foregrounded. Voice features remain separate and user-started.

## WhatsApp message drafts

Use `draft WhatsApp message Hello, are you available?` or `message on WhatsApp Hello there`. The app opens WhatsApp with the text prepared; you choose the recipient and manually review and send it. The assistant does not read private chats, extract contacts, or silently send messages.

For natural-language planning, use `plan with AI <what you want done>`. The AI response is parsed as JSON and rejected unless every step matches the local action allowlist. The resulting plan is preview-only until you confirm it. Each next step requires a separate user command.

Recurring reminders can be created with `remind me every day to study in 30 minutes` or `remind me every week to revise in 2 hours`. Each reminder repeats at the same interval after its first notification and can be stopped with `cancel reminder <task>`. The same memory, reminder, task-plan, and daily-greeting commands are available from the floating assistant in the full-control build.

## Sensitive screen actions

In the full-control build, ordinary visible buttons can be tapped on request. Labels that appear to submit, pay, transfer, delete, purchase, install, or otherwise make a consequential change are held for a second confirmation. After the assistant describes the pending tap, say `confirm action` to proceed or `cancel action` to discard it. Always review the destination app's screen before confirming.
