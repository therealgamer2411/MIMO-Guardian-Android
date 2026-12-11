# MIMO Vosk Speaker Lab

A separate Android diagnostic app used to determine whether the earlier Vosk speaker-verification failure came from the integration or from the model/audio pipeline.

## Build

From the repository root:

```bash
gradle --no-daemon -p vosk-lab :app:assembleDebug
```

The APK is written to:

`vosk-lab/app/build/outputs/apk/debug/app-debug.apk`

## First run

1. Grant microphone permission.
2. Tap **Download Vosk models**. The app downloads the Arabic small model and the Vosk speaker model into private app storage.
3. Record at least four enrollment samples. Speak naturally for 5–7 seconds for each sample.
4. Record a new verification sample.
5. Compare the raw JSON keys, `spk` vector length, `spk_frames`, RMS, and cosine score.

## What this experiment reports

- The exact JSON keys returned by Vosk.
- Whether `spk` exists and its vector dimension.
- The `spk_frames` value.
- Recognized text and a short raw JSON excerpt.
- Cosine similarity against the locally enrolled sample centroid.

The lab intentionally does **not** make an automatic identity decision. A threshold must be calibrated with repeated recordings of the account owner and multiple other speakers, across different distances, noise levels, and phone positions.

## Separation from the submission app

The lab has its own Gradle project, application ID (`com.mimo.guardian.vosklab`), and APK. It is not a dependency of MIMO Guardian. The submission app uses Moonshine for Arabic speech recognition and does not load Vosk or a speaker model.
