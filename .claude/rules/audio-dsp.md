---
paths:
  - "app/src/main/java/com/fitzy/torio/player/VoiceDspEnhancer.kt"
  - "app/src/main/java/com/fitzy/torio/audio/dsp/**"
---
# Audio DSP rules
- Effects attach to the player's audio session only (stock `Equalizer`, `LoudnessEnhancer`, `DynamicsProcessing`); wrap every effect call in `runCatching` (devices differ).
- Narrator boost: the EQ band nearest 2.5 kHz gets +3.5 dB (350 mB; +6.5 was harsh), clamped to the device band range. Keep other lifts <= +3 dB.
- Isolate voice = EQ cut (<120 Hz, >6 kHz) + MBC downward expander (gate -42 dB, 4:1). It ducks quiet music/noise; it cannot separate music under speech (needs an ML model).
- Skip silence uses ExoPlayer's `skipSilenceEnabled` (its detector threshold is fixed by Media3; custom -40 dB needs a custom `SilenceSkippingAudioProcessor`, not done).
- Sleep timer: 60 s linear fade via `player.volume`, always restored to 1f on cancel/shake/finish. Pure maths lives in `audio/dsp/SleepTimer.kt` (unit-tested).
