---
paths:
  - "app/src/main/java/com/fitzy/torio/player/VoiceDspEnhancer.kt"
  - "app/src/main/java/com/fitzy/torio/audio/dsp/**"
---
# Audio DSP rules
- Effects attach to the player's audio session only (stock `Equalizer`, `LoudnessEnhancer`, `DynamicsProcessing`); wrap every effect call in `runCatching` (devices differ).
- Narrator boost: the EQ band nearest 2.5 kHz gets +6.5 dB (650 mB), clamped to the device band range. Keep other lifts <= +3 dB.
- Skip silence uses ExoPlayer's `skipSilenceEnabled` (its detector threshold is fixed by Media3; custom -40 dB needs a custom `SilenceSkippingAudioProcessor`, not done).
- Sleep timer: 60 s linear fade via `player.volume`, always restored to 1f on cancel/shake/finish. Pure maths lives in `audio/dsp/SleepTimer.kt` (unit-tested).
