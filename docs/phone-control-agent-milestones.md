# Phone-control agent milestone status

This is a sideload-only Full Control build. It is an opt-in accessibility assistant, not a device-owner app and not an unrestricted Android automation framework.

## Implementation status

| Milestone | Implemented in source | Verification |
|---|---|---|
| 1. Accessibility foundation | Full Control service, foreground package tracking, Compose control center, Back/Home/Recents/Notifications/Quick Settings, lock/power/split-screen actions | Build and Android 9 device verification pending |
| 2. Perception/context | Bounded accessibility-tree reader, keyboard window detection, lock/screen-interactive checks, battery/network/orientation context, API 30+ local screenshot capture | Android 9 has no Accessibility screenshot API; tree reading only. Secure-window behavior varies by API |
| 3. Gestures | Node taps, ordinal taps, swipe/scroll, double tap, long press, drag, multi-finger swipe, pinch, edge swipe | Gesture behavior must be tested on Samsung Android 9 and target apps |
| 4. User arbitration | Click/scroll accessibility events cancel active plans; master switch is re-read at dispatch | Android does not expose every raw touch to an ordinary AccessibilityService; instant yield cannot be guaranteed for every app |
| 5. Planner | Constrained action allowlist, strict JSON-only parsing, bounded fields, screen text excluded from planner input | Unit tests added; CI not yet observed |
| 6. Safety gate | Master autonomy OFF by default, protected-app list, financial/settings/installer heuristics, game observer-only, password/OTP field filtering, exact package/screen/node confirmation with 15-second expiry, owner-only irreversible actions | App identification is heuristic; user should add unknown financial apps and games to the protected list |
| 7. Executor/verifier | Sequential task runner, UI-change verification, cancellation, 8-step cap, 30-second task cap, 8-second no-progress cap | Physical interaction tests pending |
| 8. Emergency/indicator | Persistent status notification with Stop action, overlay Stop button, task status notification | Notification permission/OEM overlay behavior requires device verification |
| 9. Local security/audit | Android Keystore AES-GCM, fresh IV per write, encrypted audit and pending plan, separate learning key, learning OFF by default and crypto-shred path, app backup disabled | Keystore behavior and restore/backup checks require device testing |
| 10. App/system integration | Metadata-only notifications with open/dismiss/snooze, media session controls, volume/torch/DND/brightness, Settings panels, camera launch, user-reviewed SMS/email/dialer intents | Individual device controls require their user-granted access and OEM testing |

## Deliberate safety restrictions

- No automated message sending, payment, transfer, purchase, deletion, installation, permission grant, or security-setting change.
- WhatsApp notification bodies are not read; automatic replies and RemoteInput sending are disabled.
- Password and authentication-code fields are excluded from screen reading and text entry.
- Financial apps, Settings, package installer screens, and Android-classified games are blocked from agent interaction. Add any app not recognized by the heuristic to the protected package list.
- Screen text is not included in the LLM planning prompt. Model output is parsed as strict JSON and validated against an action allowlist.
- Game observation is allowed; injected input is blocked for apps Android classifies as games.
- Screenshots remain local and are not uploaded or saved by this control loop.
- Android 9 cannot use `AccessibilityService.takeScreenshot()`; that API starts at API 30. A MediaProjection-based Android 9 capture flow is not included yet.
- Secure-window recognition is not universal on Android 9. Android 14+ exposes a specific secure-window screenshot failure; older versions/OEMs may not reliably identify every `FLAG_SECURE` window.
- Accessibility events do not expose every raw user touch. Event-based cancellation is best-effort and cannot guarantee zero contention in every app.

## Release gate

Do not merge or distribute this revision as production-ready until:
1. Safe and Full Control debug variants compile.
2. Unit tests and lint pass on the latest commit.
3. Full Control is installed and exercised on the target Samsung Android 9 device.
4. Tests confirm master-off behavior, stop notification, password/OTP blocking, protected-app blocking, game observer-only behavior, confirmation expiry/state binding, and local encrypted storage.
