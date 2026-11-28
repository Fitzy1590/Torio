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

## Studio DSP + neural isolation (Phase 3, planned; not built)
- Float path: `ENCODING_PCM_FLOAT` end to end via a Media3 `AudioProcessor` chain (`audio/dsp/StudioAudioDSPChain.kt`); resample to 48 kHz once, at the head of the chain.
- Chain order: high-pass 80 Hz -> neural isolator (optional) -> chest warmth 120-250 Hz -> de-esser 5-8 kHz (lookahead) -> linear-phase FIR EQ, 2.5 kHz formant +6.5..+12 dB -> limiter. Existing stock-effect path stays as the fallback when the float path is off or fails.
- Native code (`app/src/main/cpp/voice_isolation_jni.cpp`): no allocation, locks or JNI callbacks on the audio thread; buffers preallocated in `init`; on any ONNX error pass audio through unchanged.
- Neural isolator is built: `app/src/main/cpp/` (DfnEngine = libDF port + ONNX Runtime) behind `audio/dsp/NativeVoiceIsolator` + `NeuralVoiceIsolatorProcessor`. Models in `assets/dfn3/` are stateful rewrites (`tools/dfn/make_stateful.py`); change the C++ only with `tools/dfn/run_host_test.sh` passing (parity vs numpy, < -90 dB).
- Window is the Vorbis window (as DeepFilterNet), not Hann; fft 960, hop 480 (50% overlap). Latency is about (block+3) hops = 40-70 ms, not < 15 ms: the model needs 2 frames of look-ahead. Chain order: Resample48kProcessor -> neural isolator -> StudioAudioDSPChain.
- Inference speed on a phone is unmeasured (x86 host: about 0.4-0.9 ms per 10 ms hop); read `msPerHop` on device before enabling by default.
- Proof first: a failing C++/JVM test (OLA reconstruction error, phase continuity at frame joins) before any glitch fix.
