# Proactive call automation — implementation boundary

## What this first implementation adds

- Local opt-in preferences for reminder calls, configured-event calls, and scheduled check-ins. All are OFF by default.
- E.164 phone-number validation for the destination number.
- Quiet-hour checks (default 22:00–07:00).
- A conservative daily call cap (default 2, configurable up to 5).
- Notification fallback enabled by default.
- A provider interface that keeps the Android client separate from the telephony vendor.

## Important: real calls are not active yet

This module deliberately does not dial a number. A real cellular call needs a supported voice provider, a server-side endpoint, verified destination ownership, provider credentials stored only on the server, and billing/consent setup. Do not put a provider secret in the APK. Provider availability and caller-ID rules must be checked for Nigeria before choosing one.

## Planned end-to-end flow

1. An explicitly configured reminder, event rule, or check-in schedule fires.
2. The app checks master opt-in, category opt-in, quiet hours, destination verification, and the daily cap.
3. The server re-checks the policy and idempotency key before requesting a call from the provider.
4. If calling is unavailable, blocked, or over the limit, the app posts a normal notification when fallback is enabled.
5. The user can pause call automation or cancel a scheduled check-in at any time.

## Safety defaults

- No ambient microphone, location, contacts, or message monitoring is introduced.
- No event triggers are inferred from private activity. The user must configure each trigger.
- No call is placed during quiet hours or without category-specific opt-in.
- No automatic retries are enabled until provider delivery callbacks and rate limits are implemented.
- The app must not claim a call was placed until the provider confirms acceptance.
