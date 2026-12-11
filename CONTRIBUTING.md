# Contributing to MIMO Guardian

Thanks for helping improve MIMO Guardian.

## Before changing code

1. Read [the technical overview](docs/PROJECT_OVERVIEW_AR.md).
2. Keep manual SOS and fall SOS independent from microphone access and voice recognition.
3. Do not describe Google Nearby Connections as Bluetooth SIG Mesh.
4. Do not describe the current Moonshine phrase detector as speaker verification or general conversational AI.
5. Do not claim field reliability from unit tests or a successful CI build.

## Local verification

Use JDK 17 and Gradle 8.9:

```bash
gradle --no-daemon :app:assembleDebug
gradle --no-daemon :app:testDebugUnitTest
```

## Safety rules for testing

- Use synthetic test incidents and test endpoints.
- Never test fall detection by intentionally performing a dangerous fall.
- Never send test messages to real emergency services.
- Do not commit real names, email addresses, precise locations, credentials, API keys, or raw voice recordings.
- Record device model, Android version, build commit, permissions, and actual result for every physical-device test.

## Pull requests

Include:
- What changed and why.
- Screens or logs when relevant.
- Build and unit-test results.
- Physical-device test results separately, clearly labeled as not run when unavailable.
- Any known limitations or permission changes.
