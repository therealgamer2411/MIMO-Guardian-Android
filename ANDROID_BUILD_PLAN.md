# MIMO Guardian Android

This Android application is developed in its own repository, separate from the original hackathon submission.
The original MIMO-Guardian repository and its existing `test.html` development branch are not modified.

## Product principles

- Android-native Kotlin application; phone-only, no wearable dependency.
- Offline-first emergency propagation; internet is an optional bridge, never a prerequisite for local relay.
- Every participating installation may receive an informational nearby-emergency notification and automatically relay authenticated packets.
- The receiving user is not asked to accept, reject, or manage an emergency for relay to continue.
- Emergency identity remains stable across hops. Location updates are versioned and timestamped; stale updates must never replace newer fixes.
- Sensitive victim details are encrypted for authorized recipients. Relay nodes should carry the minimum routing envelope needed to propagate an alert.
- No claim of medical-grade detection or guaranteed rescue.

## Current foundation

- Compose application shell.
- Emergency packet model with stable SOS ID, expiry, hop limit, status, and versioned location.
- In-memory relay/deduplication store.
- Unit tests for first receipt, duplicate suppression, location ordering, and expiry.
- GitHub Actions workflow for debug APK build and JVM unit tests.

## Next implementation milestones

1. Android sensor collection and permission/runtime capability checks.
2. Durable Room-backed emergency inbox and relay queue.
3. Cryptographic identity, signed packets, encrypted recipient payloads, replay protection.
4. Nearby transport adapter and device discovery.
5. Multi-hop routing, acknowledgements, retries, and bounded store-and-forward.
6. Foreground service and Android-version-specific background behavior.
7. Emergency notifications and privacy-preserving proximity presentation.
8. Location acquisition and sequenced updates.
9. Guardian detection pipeline ported from the existing JS implementation with parity fixtures.
10. Multi-device field testing and battery profiling.

## Important transport constraint

A multi-hop mesh is an application-level routing protocol built on top of available peer-to-peer links. A transport SDK that connects nearby devices does not, by itself, guarantee multi-hop routing, background availability, or delivery. These must be implemented and verified separately.

## Build

The GitHub Actions workflow uses JDK 17 and Gradle 8.9 to build the debug APK and run unit tests. No signing key is committed. A debug APK is not a production release.
