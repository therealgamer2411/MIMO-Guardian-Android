# MIMO Guardian Android — Device Validation Plan

This plan is for controlled engineering tests only. Do not rely on this development build for personal safety or emergency response.

## Before testing
- Use at least two Android phones for peer discovery and a third phone for multi-hop relay tests.
- Install the same build on every phone.
- Enable Bluetooth and Wi-Fi manually.
- Grant only the runtime permissions requested by the app.
- Keep the phones charged and record Android version, device model, battery level, and Google Play services version.
- Use test incidents only; do not enter real medical or personal information.

## Test sequence

### A. App startup and permissions
1. Install and launch the app.
2. Verify that the home screen opens without crashing.
3. Start relay with permissions granted.
4. Deny one permission and verify the app explains what is unavailable without crashing.
5. Stop relay and verify the foreground notification is removed.

### B. Nearby transport
1. Start relay on two phones with Bluetooth and Wi-Fi enabled.
2. Keep devices within a few meters.
3. Verify each phone reports a peer connection.
4. Turn off Wi-Fi or Bluetooth on one phone and verify a clear transport error is shown.
5. Restore radios and verify discovery can recover.

### C. Relay and duplicate handling
1. Publish a synthetic test alert from phone A.
2. Verify phone B receives and stores it.
3. Send the same packet again and verify it does not create a second incident notification.
4. With phone C in range of B but not A, test whether B can forward the packet to C.
5. Repeat after temporarily disconnecting C, then reconnect it and verify pending relay replay.

### D. State and location ordering
1. Send an active test incident with location sequence 1.
2. Send a newer signed revision with location sequence 2.
3. Send the older revision again.
4. Verify sequence 1 cannot overwrite sequence 2.
5. Send a signed cancellation and verify the incident is no longer active.
6. Replay the earlier active revision and verify it cannot reactivate the incident.

### E. Fall-detection heuristic
1. Test only in a safe, controlled environment.
2. Do not intentionally fall or perform dangerous movements.
3. Verify the sensor monitor can be enabled and disabled.
4. Verify a candidate event displays a cancellation countdown.
5. Verify cancellation stops the pending alert.
6. Record false positives and false negatives; sensor heuristics are not medical-grade.

## Required evidence per test
Record: test ID, device model, Android version, build commit, expected result, actual result, screenshot/log if available, and pass/fail.

## Known platform limitations
- Android may stop background work under battery restrictions, force-stop, reboot, or process death.
- Nearby Connections requires compatible Google Play services and supported radios.
- Bluetooth/Wi-Fi availability and peer range vary by device and environment.
- A successful local relay test does not prove nationwide reachability or guaranteed delivery.
