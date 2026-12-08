# MIMO Guardian Android

Independent Android-native Kotlin implementation by Stack Core Systems / Media First. The original hackathon repository is separate and is not modified by this project.

## Implemented foundation

- Kotlin + Jetpack Compose application shell.
- Room database, DAO and transactional repository for durable emergency records.
- Room migration for persisted signed-envelope bytes.
- Versioned emergency packet with stable SOS ID, expiry, hop budget, revisioned state and sequenced location.
- Merge rules prevent stale location and stale status revisions from overwriting newer state.
- Terminal status updates remain relayable until expiry/hop budget.
- Android Keystore EC signing and RSA-OAEP/AES-256-GCM recipient-encryption primitives.
- Signed envelope binds origin ID to SHA-256 public-key fingerprint.
- Mutable hop count is excluded from the origin signature so relays can increment it without impersonating the origin; expiry and max-hop policy remain in the signed incident content.
- Versioned JSON codec with packet and envelope size bounds.
- Google Nearby Connections P2P Cluster adapter, bounded to 12 concurrent/pending peers.
- Application-level store-and-forward router, duplicate suppression, persistent outgoing frames and replay on peer connection.
- User-initiated connected-device foreground service and Arabic informational relay notifications.
- Runtime permission policy and Bluetooth/Wi-Fi radio preflight; radios are not enabled programmatically.
- Unit tests for first receipt, duplicate suppression, location ordering, expiry, terminal status revisions and hop increment.

## Security boundaries still open

- A valid self-signature proves integrity and key continuity, not real-world identity. Verified contact/key enrollment, trust decisions and revocation are not implemented.
- Recipient encryption primitives exist, but key exchange, contact directory, and end-to-end recipient selection are not integrated.
- The current relay hop count is mutable routing metadata. Deduplication and expiry reduce loops, but a malicious relay could rewrite hop count; a cryptographic per-hop proof chain is a future hardening item.
- Rate limiting, abuse reporting and bounded database retention require further hardening before broad deployment.

## Remaining milestones

1. Complete contact identity enrollment, key trust and revocation.
2. Add authenticated recipient-key exchange and encrypted emergency detail workflow.
3. Add emergency creation flow and live location updates with precise permission handling.
4. Port Guardian detection logic from the original JavaScript implementation with parity fixtures.
5. Add sensor collection, calibration, false-positive handling and battery-aware operation.
6. Harden relay abuse controls, per-hop proof, queue retention and ACK/retry behavior.
7. Validate foreground-service behavior and multi-hop propagation across several physical Android devices.
8. Run battery, thermal, radio-loss, offline and force-stop tests.

## Build and verification

CI uses JDK 17 and Gradle 8.9 to run `assembleDebug` and `testDebugUnitTest`, then uploads a debug APK artifact. A debug APK is not a signed production release. No real-world rescue or medical reliability claim is made.
