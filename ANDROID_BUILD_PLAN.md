# MIMO Guardian Android

Independent Android-native Kotlin implementation by Stack Core Systems / Media First. The original hackathon repository is separate and is not modified by this project.

## Current engineering foundation

- Kotlin + Jetpack Compose Android application shell.
- Room database for durable emergency records.
- Emergency DAO and repository with transactional merge/write.
- Versioned emergency envelope with stable SOS ID, origin, expiry, hop budget, state revision and timestamped location sequence.
- Deterministic merge rules: stale location updates cannot replace newer fixes; stale status revisions cannot reactivate cancelled/resolved incidents.
- Terminal state updates remain eligible for relay until expiry/hop limit, so cancellation/resolution can propagate.
- Versioned JSON wire codec with a 64 KiB input/output bound.
- Unit tests for first receipt, duplicate suppression, location ordering, expiry, terminal status revisions and hop increment.
- GitHub Actions workflow configured for pushes to `main` and `android/**`, plus pull requests and manual dispatch.

## Important security boundary

The current wire codec is serialization only. It does not authenticate a sender or encrypt victim data. The repository must not treat decoded packets as trusted. The persistent repository documents that packets must pass transport authentication before acceptance. Real signature verification, key provisioning, recipient encryption, replay protection and revocation are not implemented yet.

## Important transport boundary

A multi-hop mesh is an application-level routing protocol built on top of peer-to-peer links. A nearby-connections SDK alone does not provide end-to-end multi-hop delivery, background availability or guaranteed delivery. Discovery, forwarding, acknowledgements, retry/backoff, deduplication, bounded queues and durable store-and-forward still need implementation and multi-device testing.

## Next milestones

1. Cryptographic identity and authenticated packet envelope; recipient encryption for sensitive details.
2. Nearby device discovery and peer transport adapter.
3. Multi-hop routing engine with ACKs, retries, TTL/hop budget and queue limits.
4. Foreground service, user consent controls and Android background restrictions.
5. Informational nearby-emergency notifications that do not require recipient interaction for relay.
6. Sensor/location collection with explicit runtime permission and capability checks.
7. Port Guardian detection logic from the original JavaScript implementation with parity fixtures.
8. Multi-device field testing, battery profiling and failure-mode testing.

## Build and verification

CI uses JDK 17 and Gradle 8.9 to run `assembleDebug` and `testDebugUnitTest`, then uploads a debug APK artifact. A debug APK is not a signed production release. No real-world rescue or medical reliability claim is made.
