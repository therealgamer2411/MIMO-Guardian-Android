# MIMO Guardian — Android

**An Android-native safety and emergency-relay application by Stack Core Systems / Media First.**

This repository is the independent Kotlin implementation. The original hackathon repository remains separate and is not modified by work here.

## Development status

This is an early engineering foundation, not a finished or safety-validated emergency service.

- Kotlin + Jetpack Compose application shell
- Emergency packet model with stable incident identity, expiry and hop limits
- Initial in-memory deduplication and location-update ordering
- GitHub Actions build and unit-test workflow

## Build

The CI workflow uses JDK 17 and Gradle 8.9:

```bash
gradle --no-daemon :app:assembleDebug
gradle --no-daemon :app:testDebugUnitTest
```

## Safety and privacy

A nearby device may relay a minimal emergency envelope without requiring its owner to accept or manage the incident. Sensitive victim details must be encrypted for authorized recipients. Multi-hop routing, cryptographic verification, durable storage, Android background behavior and real-device testing remain implementation tasks.

This software is not a medical device, does not guarantee detection or delivery, and must not be relied on as a substitute for emergency services.

## Ownership

Copyright © Mohamed Abdallah and Stack Core Systems / Media First.
