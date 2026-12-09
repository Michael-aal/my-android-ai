# Security policy

## Supported distribution variants

This project intentionally maintains two Android distribution variants:

- **Full Control** is the feature-complete variant. It includes the optional Accessibility service for user-initiated cross-app assistance. The service is not silently enabled: the device owner must enable it in Android Settings.
- **Safe** is the reduced-capability alternative. It does not package the Accessibility service.

Neither variant should be presented as guaranteed to pass Google Play Protect. A Play Protect warning is a signal to investigate the exact APK and its source, not proof by itself that an APK is malicious.

## Permission and accessibility principles

1. Request runtime permissions only when the user invokes the feature that needs them.
2. Explain the purpose and scope of sensitive permissions before sending the user to Android Settings.
3. Keep Accessibility disabled until the device owner explicitly enables it in Android Settings.
4. Do not collect or upload screen contents or accessibility events for background monitoring.
5. Keep consequential actions (sending, paying, transferring, deleting, buying, submitting, or confirming) behind an explicit second confirmation.
6. Keep contact/group allowlists and WhatsApp autonomy opt-in, visible, and revocable.
7. Never bypass, suppress, or instruct users to disable Play Protect to install this application.

## APK integrity and release checks

- CI builds both variants from the checked-out source using the configured Gradle 8.9 toolchain.
- CI runs the unit-test tasks for both variants before publishing build artifacts.
- CI emits SHA-256 checksums for generated APKs.
- CI artifacts are short-lived debug builds, not production releases.
- A successful build or checksum verifies build output/integrity only; it is not a malware verdict, Play Protect approval, or proof of release signing.

## Reporting a security issue

Do not publish API keys, personal data, chat contents, or exploit details in a public issue. Report suspected vulnerabilities privately to the repository maintainer.
