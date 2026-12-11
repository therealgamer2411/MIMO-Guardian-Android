# MIMO Guardian Android — Device Validation Plan

This plan records the regression test procedure. Version 0.6.2 has passed the project owner's user-reported phone acceptance test; this does not constitute medical certification or a guarantee for every device. Do not rely on the app as the sole means of emergency response.

## Before testing
- Use at least two Android phones for peer discovery and a third phone for multi-hop relay tests.
- Install the same production-app APK on every phone.
- Record Android version, device model, battery level, Google Play services version, app commit, and granted permissions.
- Use synthetic incidents only; do not enter real medical or personal information.
- Never test fall detection by intentionally performing a dangerous fall.

## Test sequence

### A. App startup and permissions
1. Install and launch the app.
2. Verify that the home screen opens without crashing.
3. Grant the required Bluetooth/Nearby and location permissions separately.
4. Deny one permission and verify the app explains what is unavailable without crashing.
5. Start and stop relay; verify the foreground notification appears and is removed as expected.

### B. Nearby transport and Bluetooth-only mode
1. Start relay on two phones with Bluetooth enabled and Wi-Fi enabled.
2. Keep devices within a few meters and verify peer discovery/connection.
3. Turn Wi-Fi off on both phones while leaving Bluetooth enabled.
4. Verify discovery and connection can still start through Nearby Connections, subject to Android permissions and Google Play services.
5. Send a synthetic packet and verify the peer receives it.
6. Turn Bluetooth off on one phone. Verify the app reports that Bluetooth is disabled and stops discovery/advertising.
7. Restore Bluetooth and verify discovery can recover.
8. Repeat on Android 13+ with the required Nearby Wi-Fi permission granted; separately record behavior when that permission is denied.

### C. Relay and duplicate handling
1. Publish a synthetic test alert from phone A.
2. Verify phone B receives and stores it.
3. Send the same packet again and verify it does not create a second incident notification.
4. Place phone C within range of B but outside A's range, then test whether B forwards the packet to C.
5. Disconnect C temporarily, reconnect it, and verify pending relay replay.
6. Record whether A→B→C worked over actual radios; do not substitute a unit test or UI simulation for this result.

### D. State and location ordering
1. Send an active test incident with location sequence 1.
2. Send a newer signed revision with location sequence 2.
3. Send the older revision again.
4. Verify sequence 1 cannot overwrite sequence 2.
5. Send a signed cancellation and verify the incident is no longer active.
6. Replay the earlier active revision and verify it cannot reactivate the incident.

### E. Fall-detection heuristic
1. Test only in a safe, controlled environment using safe movement and sensor playback where possible.
2. Verify the sensor monitor can be enabled and disabled.
3. Verify a candidate event displays an audible/vibration cancellation countdown.
4. Verify cancellation stops the pending alert.
5. Record false positives and false negatives; sensor heuristics are not medical-grade.

### F. Moonshine voice path and first-aid assistant
1. Grant microphone permission while the app is visible.
2. Enable voice monitoring and verify the foreground notification and listening state.
3. Speak a supported test phrase from the documented list and record transcript and trigger result.
4. Test unrelated speech and background noise; record false activations and missed phrases.
5. Verify partial transcript feedback is visible while listening.
6. Open the first-aid assistant, allow each spoken prompt to finish, and verify microphone listening starts automatically.
7. Test the 12-second no-response timeout, one repeat, and final bystander guidance using a controlled test.
8. Do not claim speaker identity verification: the current production voice engine is Moonshine-only and does not verify the speaker.

### G. Foreground service and background recovery
1. Start relay and enable fall monitoring.
2. Confirm the persistent MIMO Guardian foreground notification is visible.
3. Press Home and leave the app in the background for at least 15 minutes.
4. Lock the screen and verify the notification remains visible.
5. Reopen the app and compare dashboard state, notification, and peer count.
6. Toggle Bluetooth off and on from Android Quick Settings; verify loss-of-transport reporting and discovery recovery.
7. Repeat with Wi-Fi disabled/restored while Bluetooth remains enabled.
8. If available, compare vendor battery settings for unrestricted and default behavior.
9. As a separate recovery test, force-stop the app in Android Settings. Record that automatic restart is not expected until the user opens it again.
10. If Android independently kills the process without force-stop, observe whether START_STICKY recreates the service and restores saved preferences.

## Required evidence per test
Record test ID, device model, Android version, build commit, permissions, expected result, actual result, screenshot/log if available, and pass/fail. Mark tests as **not run** when no physical device was available.

## Known platform limitations
- Nearby Connections requires compatible Google Play services, supported radios, and runtime permissions.
- The app requires Bluetooth to be enabled before starting nearby discovery. Wi-Fi is optional at the app's start gate, but Android 13+ may still require the Nearby Wi-Fi permission.
- Bluetooth/Wi-Fi availability, peer range, and selected transport vary by device and environment.
- Android may stop background work under battery restrictions, force-stop, reboot, process death, or microphone privacy controls.
- A successful local relay test does not prove nationwide reachability or guaranteed delivery.
- A successful server response does not prove that a person or emergency service received or acted on the alert.
