# MIMO Guardian — Voice Distress Pipeline

## Current Android implementation

- **Moonshine Arabic Tiny Streaming** performs live Arabic speech-to-text locally on the phone.
- Vosk is **not** used to recognize distress words. The Vosk Arabic acoustic model and Vosk speaker model are used only to extract a speaker vector from a completed audio segment after Moonshine recognizes a possible distress phrase.
- The APK bundles the model assets. On first use, the app copies/extracts them into its private app storage; the user does not download a separate model after installation.
- Voice enrollment collects at least four separate natural speech samples, each long enough to produce a usable speaker vector (the UI asks for about 4–5 seconds per sample).
- The owner template is averaged and encrypted with AES-GCM using a key held by Android Keystore.
- During monitoring, Moonshine transcribes continuously. Vosk speaker extraction runs only for completed candidate distress utterances, not every ordinary sentence.
- A `VOICE_DISTRESS` incident is eligible only when a supported distress phrase is recognized and the extracted speaker vector reaches the configured owner-similarity threshold.
- Raw microphone audio and speaker vectors are not included in the cloud dispatch payload.

## Device setup

1. Grant microphone permission while the app is visible.
2. Choose **تسجيل صوت صاحب الحساب** and speak four different natural sentences, approximately 4–5 seconds each. Wait for the app to confirm every sample and completed enrollment.
3. Enable **تشغيل المراقبة**. Android displays an ongoing foreground-service notification while the microphone is active.
4. For a controlled test, speak a supported phrase such as **الحقوني** or **ساعدوني**. A phrase from another speaker should fail the current owner-vector comparison.

## Model and biometric caveats

- The embedded Moonshine Arabic model supports Arabic streaming transcription, but its published benchmark is not an Egyptian-dialect guarantee. Recognition of Egyptian colloquial speech must be measured on target phones in realistic noise.
- The current owner-match threshold in `VoiceDistressEngine` is **0.55**. This is a provisional engineering threshold, not a validated biometric operating point. It must be calibrated using genuine-owner, other-speaker, noisy-audio, replay, and voice-clone samples before any public safety claim.
- Speaker embeddings alone do not provide robust liveness or replay resistance. A recording or high-quality voice clone may spoof a voice comparison. Do not describe the voiceprint as unspoofable identity proof.
- Android/OEM battery management, force-stop, microphone privacy controls, foreground-service policy, and device reboot can interrupt background capture. A visible foreground notification indicates that the service is running; it does not guarantee uninterrupted monitoring in every device state.
- The user must be able to trigger manual SOS or fall SOS without voice enrollment, microphone permission, or a successful speaker match.

## Independent emergency triggers

MIMO Guardian has three separate SOS paths:

1. **Manual SOS:** the user taps the SOS control. It does not require microphone access or voice enrollment.
2. **Possible fall / unconscious user:** the accelerometer + gyroscope fall pipeline checks a free-fall → impact → post-impact stillness sequence and opens a 20-second audible/vibration cancellation window. It does not require speech recognition or an enrolled voiceprint.
3. **Spoken distress:** Moonshine recognizes a configured distress phrase, then Vosk extracts the speaker vector and the app compares it with the enrolled owner template. The biometric gate applies only to this spoken trigger.

The fall detector is a sensor heuristic, not a medical diagnosis. Sensitivity, false-positive rate, and missed-fall rate require field validation on multiple phone models and safe controlled movements. A phone not being carried, unavailable sensors, a dead battery, force-stop, or OS restrictions can prevent detection.

## End-to-end validation still required

The Android project has unit tests for core logic, but a passing unit-test suite does not establish real-world emergency delivery. Test voice recognition, owner matching, fall cancellation, audible alert behavior, Bluetooth/Wi-Fi recovery, multi-hop relay between physical phones, cloud endpoint acceptance, email delivery, and dashboard display separately. A server accepting a request does not prove that a person or emergency service received or acted on it.
