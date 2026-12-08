# MIMO Guardian — Voice Distress Pipeline

## Current implementation
- Vosk Arabic speech recognition and Vosk speaker-identification model run locally on the Android device.
- Model archives are downloaded once into the app-private files directory and extracted with path traversal protection.
- Four recognized utterances with speaker vectors are combined into an owner template.
- The template is encrypted with AES-GCM using an Android Keystore key.
- A distress phrase is eligible to create a `VOICE_DISTRESS` incident only when a speaker vector exists and its cosine similarity reaches the configured threshold.
- Raw microphone audio and speaker vectors are not included in the cloud dispatch payload.

## Device setup
1. Grant microphone permission while the app is visible.
2. Choose **تسجيل صوت صاحب الحساب** and speak naturally in at least four separate short utterances. Wait for the notification to confirm each sample and completion.
3. Choose **تشغيل المراقبة**. The app keeps a visible foreground-service notification while the microphone is active.
4. Speak a supported Arabic distress phrase to test. A non-owner voice should not pass the owner-vector check.

## Model and operational caveats
- The current compact Arabic model is Vosk `vosk-model-small-ar-tn-0.1` (Tunisian Arabic). It is selected to limit device memory/storage use; Egyptian dialect accuracy must be measured on target phones.
- The speaker threshold (0.80) is a conservative initial engineering value, not a validated biometric operating point. Calibrate with genuine-owner and impostor samples before any public safety claim.
- Speaker embeddings alone do not provide robust liveness or replay resistance. A recording or high-quality voice clone may still spoof a voice biometric. Do not market this as unspoofable identity proof.
- Android/OEM battery management, force-stop, microphone privacy controls, and foreground-service policy can interrupt background capture. The service must remain visibly active; this is not a guarantee of uninterrupted monitoring after force-stop or reboot.
- A successful local speaker match and phrase recognition still require end-to-end field validation of Mesh delivery, backend dispatch, email, and dashboard updates.


## Two independent SOS triggers
MIMO Guardian has two independent automatic triggers:
1. **Possible fall / unconscious user:** the accelerometer + gyroscope fall pipeline creates a `POSSIBLE_FALL` incident after the impact/stillness heuristic and a 20-second cancel window. It does not require microphone permission, speech recognition, or an enrolled voiceprint. If the user cannot speak or is unconscious, this path can still publish the alert.
2. **Spoken distress:** the offline speech recognizer detects a configured Arabic distress phrase and the speaker embedding must match the enrolled account owner before creating a `VOICE_DISTRESS` incident. This biometric gate applies only to this spoken trigger.

Manual SOS is also independent. A fall alert must never be blocked because voice enrollment is missing, voice recognition is stopped, the speaker does not match, or the microphone is unavailable.

The fall detector is a sensor heuristic, not a medical diagnosis. The 20-second cancellation window, sensitivity, false-positive rate, and missed-fall rate need field calibration. A phone not being worn or carried, sensor failure, a dead battery, force-stop, or OS restrictions can prevent detection.
