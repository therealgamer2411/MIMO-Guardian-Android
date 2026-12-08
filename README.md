# MIMO Guardian — Android

**Android-native emergency awareness and offline relay application**  
Stack Core Systems / Media First

This repository is the independent Kotlin implementation. The original hackathon repository is separate and remains untouched.

## Current implementation

- Kotlin + Jetpack Compose Android app shell.
- Room database for durable emergency inbox and relay queue.
- Versioned incident packets with stable SOS identity, expiry, revisioned status and timestamped location sequence.
- Deterministic merge rules: stale locations and stale status revisions cannot overwrite newer state.
- Android Keystore EC signing identity and RSA-OAEP / AES-256-GCM recipient-encryption primitives.
- Origin-signed emergency envelope with key fingerprint binding and mutable bounded hop count.
- Google Nearby Connections peer discovery and byte transport, using the offline-capable P2P Cluster strategy.
- Application-level multi-hop store-and-forward router with deduplication, expiry, hop budget and replay of persisted outgoing frames.
- User-started connected-device foreground service; relay continues without asking each receiving phone owner to accept or press a button.
- Informational Arabic emergency notification when a new incident is received.

## Run

Open the repository in Android Studio or run the GitHub Actions workflow:

- Workflow: [Android build](.github/workflows/android-build.yml)
- The workflow is configured to build a debug APK and run JVM unit tests.
- After a successful run, the APK is uploaded as the `mimo-guardian-debug-apk` workflow artifact.

## Current limitations — important

This is an active development build, not a validated rescue or medical device.

- Nearby Connections requires Google Play services, Bluetooth/Wi-Fi radios, and runtime permissions. It can provide nearby peer-to-peer communication without mobile internet, but does not guarantee a link or delivery.
- Android's radio management behavior is changing; the app checks that Bluetooth and Wi-Fi are enabled and does not turn them on automatically.
- The current signature verifies packet integrity and binds the origin ID to a public-key fingerprint. It does **not** prove the key belongs to a real person; verified contact/key enrollment and revocation are still required.
- Recipient encryption primitives are implemented, but recipient-key exchange and contact trust management are not yet integrated into the app flow.
- Sensor-based fall detection, live GPS updates, emergency creation UI, and full battery/background field validation remain unfinished.
- Multi-hop forwarding is implemented at the application layer, but real multi-device tests are still required. A relay can be interrupted by Android force-stop, power loss, radio state, battery restrictions or device shutdown.

## Ownership

Copyright © Mohamed Abdallah and Stack Core Systems / Media First.
