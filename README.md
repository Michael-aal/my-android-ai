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
- Preview-first Context Bridge for text explicitly shared or selected from another app; shared text stays local until the user presses Send
- Local quick-response, self-hosted HTTPS Cloud, and Hybrid AI routing; Local mode is not represented as a full on-device language model
- Off-by-default WhatsApp autonomy/API/approved-context preference controls and a private-thinking, text-only reply prompt policy
- A separate full-control build with an opt-in Accessibility service for user-requested cross-app actions

## Live Vision

Open **AI Tools → Live Vision** to start a foreground camera session. The front camera is selected first; use **Switch camera** to change lenses. When microphone permission is granted, J.A.R.V.I.S. listens for a question, analyzes the latest camera frame, speaks its answer, and resumes listening. You can also type a question.

The camera preview and frame sampling run locally. The app retains only a recent compressed frame in memory and sends one JPEG snapshot to Google Gemini only when you ask a question; it does not upload a continuous video stream or save camera recordings. Stop session or close the Live Vision screen to stop the camera and microphone. Leaving the screen stops voice capture, and CameraX follows the Activity lifecycle.

Live Vision currently requires a Gemini API key saved in **Configure AI**. Camera and microphone permissions are requested when Live Vision is opened, and text questions remain available if microphone permission is declined.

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

The WhatsApp Assistant screen exposes a master autonomy switch, optional external API, approved-context learning, and exact-name allowlists for contacts and groups. All autonomy and learning preferences are off by default. The user must separately enable Android Notification access. The notification bridge only handles WhatsApp notifications that expose a visible message preview and a WhatsApp-provided Reply action, and only when the notification chat title matches an explicitly approved contact/group. It never scrapes the WhatsApp screen or private database. Group detection depends on notification metadata; unsupported or ambiguous notifications are ignored.

When API mode is off (or no key is configured), a small local intent engine responds only to a few low-risk greetings/thanks. Unknown or personal questions are left unanswered for the owner. When API mode is on and a key is configured, the selected provider may draft a reply using only the current message and this chat's opted-in local context; global assistant memories are excluded. Replies identify themselves as an AI assistant, remain text-only, and are blocked when they require owner judgment or touch restricted topics. Actual delivery still depends on WhatsApp exposing a usable notification RemoteInput action; this is not guaranteed for every chat/device/notification setting.

Approved conversation context is stored in a bounded AES-GCM encrypted local store backed by Android Keystore. Turning learning off clears that store. Nothing is cloud-synced by this feature. The master autonomy switch is checked again immediately before sending.

The app background is a locally rendered animated space scene with drifting stars, nebula movement, a planetary horizon and moving light trails. It uses no video stream or audio, and animation pauses while the app is backgrounded.

## WhatsApp screen control (full-control build)

The full-control build can use the opt-in Accessibility service for user-initiated WhatsApp UI navigation. Notification access is not required for this workflow.

Supported commands from the floating assistant:

Saved conversation directory (stored locally on this device):
- `save WhatsApp contact <name>` — save a contact label you choose.
- `save WhatsApp group <name>` — save a group label you choose.
- `list saved WhatsApp chats` — show saved contact and group labels.
- `open saved WhatsApp chat <name>` — open a saved label through WhatsApp's visible search.
- `forget saved WhatsApp chat <name>` — remove a saved label.

This is a user-curated list, not automatic enumeration of WhatsApp chats or groups. The WhatsApp screen also includes a local Conversation directory: explicitly import phone contact display names after granting Contacts permission, add group names manually, open a saved label through the foreground WhatsApp search workflow, or remove it. Imported entries store display names only (no phone numbers or message contents) and do not prove that a contact uses WhatsApp. Group names are never auto-discovered. Android's contacts permission can expose phone contacts, but WhatsApp does not expose a supported public API to enumerate personal group memberships. Group names must be added by the owner and are resolved against WhatsApp's visible search results.

- `open WhatsApp chat <exact contact or group name>` — opens WhatsApp, invokes its Search control, enters the supplied name, and opens only a unique exact visible match.
- `read current WhatsApp chat` — returns a snapshot of text currently exposed on the active WhatsApp screen. It is not a complete message history.
- `suggest WhatsApp reply` — asks the configured AI provider for a text-only suggestion based on the visible conversation. The conversation is sent to that provider for processing. The request is allowed only when the WhatsApp AI master switch is enabled and the visible chat title uniquely matches a saved contact with contact approval or a saved group with group reply assistance enabled. If the title is ambiguous or unrecognized, the request fails closed.
- `prepare WhatsApp reply <text>` — places text into a focused field only when Accessibility identifies it as WhatsApp's message composer.
- `confirm WhatsApp send` — retained as a compatibility command but deliberately does not send; the owner must review the recipient and tap WhatsApp's Send button manually.
- `cancel WhatsApp send` — discards the pending send.

This is UI automation, not a direct WhatsApp API. WhatsApp UI labels and accessibility metadata vary by version and device; ambiguous search results, missing controls, or unrecognized composer fields fail closed. The owner must keep WhatsApp in the foreground during these actions. No background chat scraping is performed. Device-level testing is required before relying on this workflow.

## WhatsApp multi-chat review queue

On the WhatsApp page, choose **Create multi-chat review queue** to select several saved contacts and/or manually saved groups and enter one task goal. The app creates a separate local queue item for each selected conversation, preserving its target name, contact/group type, objective, and review status. Use **Open** to navigate to one selected conversation, then read the visible screen and request a reply suggestion as needed. Mark an item **Reviewed** when you have finished reviewing it, or **Skip** to leave it aside. The queue can be paused and resumed from the same page.

The queue is a task organizer, not an unattended messaging bot: it does not auto-open chats in the background, generate or send messages on its own, or bulk-message contacts/groups. Each reply remains subject to your review and the existing explicit send-confirmation step. Queue data is stored locally on the device and is capped at 50 items.

## WhatsApp message drafts

Use `draft WhatsApp message Hello, are you available?` or `message on WhatsApp Hello there`. The app opens WhatsApp with the text prepared; you choose the recipient and manually review and send it. The assistant does not read private chats, extract contacts, or silently send messages.

For natural-language planning, use `plan with AI <what you want done>`. The AI response is parsed as JSON and rejected unless every step matches the local action allowlist. The resulting plan is preview-only until you confirm it. Each next step requires a separate user command.

Recurring reminders can be created with `remind me every day to study in 30 minutes` or `remind me every week to revise in 2 hours`. Each reminder repeats at the same interval after its first notification and can be stopped with `cancel reminder <task>`. The same memory, reminder, task-plan, and daily-greeting commands are available from the floating assistant in the full-control build.

## Sensitive screen actions

In the full-control build, ordinary visible buttons can be tapped on request. Labels that appear to submit, pay, transfer, delete, purchase, install, or otherwise make a consequential change are held for a second confirmation. After the assistant describes the pending tap, say `confirm action` to proceed or `cancel action` to discard it. Always review the destination app's screen before confirming.
