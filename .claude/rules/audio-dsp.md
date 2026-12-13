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

## Pure Audio suite (Phase 5, built; not device-tested)
- Builds on the Phase 3 float chain; new stages go inside `StudioVoiceChain` (pure Kotlin, unit-tested) before any Android glue. Added order: HPF 80 Hz -> neural isolator -> warmth tracker 120-250 Hz -> exciter -> de-esser 5-8 kHz -> 5-band linear-phase EQ (formant +6.5..+12 dB) -> limiter.
- Harmonic exciter: band-limit the 4-10 kHz region, apply a soft nonlinearity (2nd + 3rd harmonic), high-pass the result, mix at <= -24 dB. It adds energy that was never in the file, so keep it subtle, default OFF, and test that output never clips.
- Chest warmth tracker: pitch estimate (autocorrelation, 80-300 Hz) steers the 120-250 Hz shelf; with no voiced frame the gain eases back to static. Must not add latency beyond the existing lookahead.
- 96 kHz: not planned. Speaker and Bluetooth sinks run at 48 kHz or lower, so 96 kHz only costs CPU [UNCERTAIN: verify on the target device with `AudioTrack.getNativeOutputSampleRate`].
- Output profile (`audio/bluetooth/BluetoothAudioOptimizer.kt`): pick Speaker or Earbud from `AudioManager.getDevices(GET_DEVICES_OUTPUTS)` (`TYPE_BUILTIN_SPEAKER`, `TYPE_BLUETOOTH_A2DP`, `TYPE_BLE_HEADSET`); re-evaluate via `AudioDeviceCallback`. Speaker = warmth + HPF + more compression. Earbud = formant boost + de-esser + stereo widening (mid/side, side gain <= +3 dB, mono-safe).
- The active A2DP codec (LDAC/AAC/aptX/LC3) is NOT readable or settable by a normal app [UNCERTAIN: `BluetoothA2dp.getCodecStatus` is not public API; verify]. The optimizer therefore sizes the AudioTrack buffer per output type and shows the device type, never a codec name it cannot confirm.
- Pure Voice toggle: master switch over the isolator + chain. Switching ramps a dry/wet mix over 20-50 ms (equal-power) so there is no click; state is saved in `Settings`.
- Latency target < 15 ms is not achievable with DeepFilterNet3 (see above); the UI states the real figure.
- NNAPI/Vulkan: CPU only today; NNAPI needs every op (GRU) supported or it falls back per-partition. Measure `msPerHop` with and without before enabling.

## Media3 1.5.1 processor rule (verified from source)
- `DefaultAudioSink` runs custom processors only on the 16-bit path; float output drops them and disables Sonic speed and silence skipping. Never `setEnableFloatOutput(true)` with `setAudioProcessors`. Float DSP lives between `ToFloatProcessor` and `ToInt16DitherProcessor`.
