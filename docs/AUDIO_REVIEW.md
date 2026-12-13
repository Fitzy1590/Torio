# Audio engine review (2026-12-13)

Scope: make the narrator's voice clear, natural and pleasant on real audiobook files, including at 1.25-2x speed. This is not text-to-speech. I found no TTS code or TTS mention in the code or docs (`grep` for TextToSpeech / tts / voice synth in `app/src`, `SPEC.md`, `FEATURE_PROGRESS.md`, `ARCHITECTURE.md`, `README.md`, `.claude`). If Luke meant AI narration, that is a separate project.

Nothing here was run on a device. No audio was listened to. Everything is read from code or from the Media3 source, or marked as inferred.

Tags used below:
- `[CODE]` read in this repo at commit 23a7a91.
- `[MEDIA3 1.5.1]` read in the Media3 source at tag 1.5.1 (the version in `app/build.gradle.kts`), fetched from GitHub on 2026-12-13.
- `[INFERRED]` reasoning from the above or from general DSP knowledge, not checked.
- Confidence: ESTABLISHED, PLAUSIBLE, UNCERTAIN, UNKNOWN.

## 0. Status after the first build (Luke asked for items 1-4)
Built in this PR, not heard or run on a device. JVM tests for the pure-Kotlin parts pass locally (21 tests: `StudioVoiceChainTest`, `LimiterAndLevelerTest`); the Android glue is checked only by CI `assembleDebug`.
- R1 + R2: sink is 16-bit again; `ToFloatProcessor` -> resampler -> isolator -> studio chain -> `ToInt16DitherProcessor` (TPDF dither). Speed (Sonic) and skip silence keep working. Settings and the diagnostics export show an "Audio pipeline" status with the reason when inactive. Still needs an app close/reopen to apply, because the processor list is built when the player service starts.
- R4: `PeakLimiter` (stereo-linked, 1.5 ms lookahead, -1 dBFS ceiling, 80 ms release) replaces the tanh clipper.
- R3: `LoudnessLeveler` (K-weighted, pause-gated, target -18 LUFS, +-12 dB, 2 dB/s) on the processed path only, reset when a different book starts; Settings switch "Level loudness between books" (default on). Target is a starting guess, not tuned by ear.
- R6: de-esser and speaker-compressor thresholds scale with a slow estimate of the narrator's speech level. Stereo channel linking is not done.
Sections 1-4 below describe the code before this change.

## 1. Headline

The "Studio voice chain", the resampler and the neural isolator cannot run in the current build, whatever the settings say. This matches the diagnostics export ("Float pipeline badge: not active", "Isolator: not running"). The sound Luke hears today comes only from the stock Android effects path (Equalizer, LoudnessEnhancer, DynamicsProcessing) plus Media3's default speed algorithm. All the 32-bit float, de-esser, linear-phase EQ and DeepFilterNet work is dormant. Fixing that is the first and biggest step, and it is small.

## 2. Audio path as built

Source file -> MediaCodec decoder -> `DefaultAudioSink` pipeline -> `AudioTrack` -> Android effect chain on the audio session (stock EQ, loudness, dynamics) -> device. `[CODE: Media3AudioService.kt:77-112, VoiceDspEnhancer.kt]`

- Player: one `ExoPlayer`, `AUDIO_CONTENT_TYPE_SPEECH`, audio focus handled, noisy-output pause. `[CODE: Media3AudioService.kt:106-107]`
- Speed: `PlaybackParameters(speed, 1f)`, 0.5-3.5x in 0.1 steps. `[CODE: PlayerConnection.kt setSpeed]`
- Stock effects (default on, `dspOn = true`): Equalizer, LoudnessEnhancer +2 dB, DynamicsProcessing (1-band compressor, limiter). `[CODE: Db.kt dspOn, VoiceDspEnhancer.kt]`
- Studio chain (default off): `Resample48kProcessor` -> optional `NeuralVoiceIsolatorProcessor` -> `StudioAudioDSPChain` (per channel: 80 Hz HPF, pitch-tracked warmth, optional exciter, split-band de-esser, 255-tap linear-phase FIR EQ, soft limiter, earbud widening, dry/wet crossfade). `[CODE: Media3AudioService.kt:97-101, StudioVoiceChain.kt]`

## 3. Findings

### F1. The Studio chain and neural isolator never run (critical)
`DefaultAudioSink.configure` adds the custom processor list (`audioProcessorChain.getAudioProcessors()`) only in the 16-bit branch. In the float branch it adds only `ToFloatPcmAudioProcessor`. `[MEDIA3 1.5.1: DefaultAudioSink.java:703-709]` ESTABLISHED. The same structure is in 1.6.1, 1.8.0 and `main`, so upgrading Media3 does not fix it. ESTABLISHED (checked those versions' source).

Consequences, by which branch a track takes:
- Decoder gives float, float output on: custom processors skipped entirely. Chain, resampler and isolator are dead.
- Decoder gives 16-bit: custom processors are present but every one of them returns `NOT_SET` for non-float input (`StudioAudioDSPChain.onConfigure`, `Resample48kProcessor.onConfigure`, `NeuralVoiceIsolatorProcessor.onConfigure`), so they are bypassed. `[CODE]`
Either way the badge stays null and `isolatorProbe` stays null, which is exactly what the export reported. The unit tests (`AudioEngineTest`, `StudioVoiceChainTest`) call the processors directly, so they could not catch this. `[INFERRED, PLAUSIBLE]`

### F2. Float mode, if it did engage, would break speed and skip silence
`shouldApplyAudioProcessorPlaybackParameters()` is false when output is float, "because SonicAudioProcessor outputs 16-bit". `[MEDIA3 1.5.1: DefaultAudioSink.java:1693-1702]` Speed then depends on `AudioTrack` playback params, which `DefaultRenderersFactory` leaves off by default (`enableAudioTrackPlaybackParams` false), and the service does not enable it. `[CODE: Media3AudioService.kt:89-96]` Sonic and `SilenceSkippingAudioProcessor` are 16-bit only (`UnhandledAudioFormatException` otherwise). `[MEDIA3 1.5.1: SonicAudioProcessor.java:181-183, SilenceSkippingAudioProcessor.java:264]` So with Studio or Neural switched on and a float decoder, playback speed and skip silence are likely ignored. PLAUSIBLE: it depends on the decoder returning float, which the renderer requests whenever the sink supports float (`MediaCodecAudioRenderer.java:1003-1008`).

Also: the final output after Sonic is 16-bit anyway, so the "32-bit float" badge overstates. Float is useful inside the chain for headroom, not at the DAC.

### F3. Settings are misleading
- Studio and Neural switches are read once in `onCreate` and say "restart app". `[CODE: Media3AudioService.kt:88, Screens.kt:389,395, Db.kt:116]` After a restart they still do nothing (F1), with no message saying why. Pure Voice pill is disabled with "Turn on Studio voice chain (restart app)". `[CODE: PureVoiceHud.kt:41]`
- Earbud/speaker buffer size is chosen once when the sink is built (line 96), so plugging in earbuds later leaves the old size. `[CODE]` (only matters once F1 is fixed)
- Diagnostics report "not active" without a reason. `[CODE: DiagnosticExporter.kt:53-58]`

### F4. The default (stock effects) path is crude and device-dependent
- On a typical 5-band stock Equalizer (centres about 60, 230, 910, 3600, 14000 Hz; device-specific, UNCERTAIN) the code yields roughly -5 dB at 60 Hz, -2 dB at 230 Hz, 0 at 910 Hz, +3.5 dB at 3.6 kHz, 0 at 14 kHz. The "narrator" band is simply the band nearest 2.5 kHz. `[CODE: VoiceDspEnhancer.kt:232-253; centres INFERRED]` A broad +3.5 dB at 3.6 kHz boosts sibilance and edge, and the stock path has no de-esser. PLAUSIBLE.
- Gain stacking: EQ +3.5, LoudnessEnhancer +2, compressor post-gain +2, so up to about +7.5 dB on mid-band content before a limiter at -2 dB. `[CODE: VoiceDspEnhancer.kt:228,263,279]` The relative order of effects on a session is not under the app's control. `[INFERRED]`
- The limiter exists only while Voice clarity or Isolate is on (`d.enabled = fx`). `[CODE: :229]`
- `DynamicsProcessing` is built for 2 channels, one band, attack 20 ms, release 250 ms, threshold -30 dB. Single-band 2:1 compression with 20 ms attack on speech can pump on loud breaths and plosives. `[CODE; audible effect INFERRED, UNCERTAIN]`
- Stock effects can be bypassed or behave differently on some OEM builds and on offload paths. `[INFERRED, UNCERTAIN]`
- Voice clarity and Studio chain both apply an EQ, so enabling both would stack two EQs. `[CODE]`

### F5. No loudness normalisation
Only a static +2 dB. No ReplayGain / R128 tag reading, no measured loudness, no leveling. Books and chapters will differ in level, which then drives whichever compressor is active. `[CODE: grep found no ReplayGain, LUFS or R128 code]` ESTABLISHED for "absent".

### F6. The limiter is a memoryless soft clipper
`StudioVoiceChain.limit` is a static curve (linear to 0.9, `tanh` above). `[CODE: StudioVoiceChain.kt:119]` It has no lookahead or release, so overshoots are shaped as harmonic distortion. It is fed by +6.5 dB of FIR formant boost, so hot masters will hit it. It is also applied again after the dry/wet mix. `[CODE: StudioAudioDSPChain.kt:337]` Inter-sample peaks are not considered. Audible effect on speech: mostly inaudible for normal levels, harsh on loud transients. PLAUSIBLE.

### F7. De-esser and dynamics use fixed absolute thresholds
De-esser threshold is a fixed 0.03 (about -30 dBFS band level, 4:1); the speaker compressor threshold is a fixed 0.06. `[CODE: StudioVoiceChain.kt:110,116]` Quiet narrators will never be de-essed, loud ones over-processed. Channels are processed independently (unlinked detectors), which can shift the stereo image on stereo books. `[CODE; consequence INFERRED]`

### F8. Time-stretch is stock Sonic
With the default setup, speed is applied by Media3 `SonicAudioProcessor`, after the custom chain and after silence skipping. `[MEDIA3 1.5.1: DefaultAudioSink.java:185-186]` Sonic is a lightweight time-domain stretcher; it is intelligible but is known for warble and "phasiness" at higher ratios. Whether it is bad enough at 1.5-2x to justify replacing it is UNKNOWN until A/B listening. Because the chain runs before Sonic, at 2x the chain and isolator must process 2x real time. `[INFERRED from order]`

### F9. Skip silence
Uses Media3 defaults: threshold level 1024/32768 (about -30 dBFS), minimum silence 100 ms, keep 20 percent of the silence, keep at most 2 s, minimum 10 percent volume. `[MEDIA3 1.5.1: SilenceSkippingAudioProcessor.java:47-71]` Narrators with a noise floor above -30 dBFS will see no skipping. `[INFERRED]` It only works on the 16-bit path (F2).

### F10. Neural isolator (DeepFilterNet3)
- Never runs today (F1).
- I found no attenuation-limit or dry-mix parameter in the engine, so suppression strength looks fixed at the model's default. `[CODE: grep "atten" in app/src/main/cpp returned nothing; UNCERTAIN, model default may bound it]` On already-clean narration, full suppression can sound "watery" or dull. INFERRED.
- Heap allocations in the per-hop path (`std::vector` creations around `dfn_engine.cpp:122,134,137,139,148,156,183`) conflict with the project's own rule (`.claude/rules/audio-dsp.md`: no allocation on the audio thread). `[CODE]` Effect: possible GC-free but allocator jitter; audible only as rare glitches. UNCERTAIN.
- Two channels = two engines, two ONNX threads each. `[CODE: voice_isolation_jni.cpp, Kotlin default threads=2]` `msPerHop` on a phone is unmeasured. `[DOCS]` At 2x speed it needs under 5 ms per 10 ms hop.
- Latency 40-70 ms, harmless for audiobooks.

### F11. Resampler
Own windowed-sinc (Blackman, 16 zero-crossings per side, 512 phases, linear interpolation between phases). `[CODE: SincResampler.kt]` Blackman gives roughly 58 dB stopband (textbook figure, INFERRED). Fine for speech, not the best available. It boxes every output sample into an `ArrayList<Float>` and re-concatenates `hist` each buffer, creating GC churn on the playback thread; the chain would run it for most audiobooks (22.05 or 44.1 kHz files). `[CODE: :181-183,194]` Audible effect small; battery and jank effect UNCERTAIN.

### F12. No dither
No dither is applied where float is reduced to 16-bit (Media3 `ToInt16PcmAudioProcessor`, or Sonic's 16-bit output). Audible only on very quiet passages and fade tails. INFERRED, low impact.

### F13. Source quality is the ceiling
Typical audiobook files are 32-96 kbps, often mono, often low-passed at 11-16 kHz. No part of the engine looks at source bandwidth or bitrate. A "harmonic exciter" can only invent highs (default off, correctly). `[INFERRED]`

### F14. CPU and battery (estimates, not measured)
- FIR: 255 taps x 48k x 2 channels is about 25 M multiply-adds per second in plain Kotlin `Double`; acceptable. Pitch tracker: about 7 M MAC/s per channel at the decimated rate. `[CODE; arithmetic mine, INFERRED]`
- Isolator is the expensive part (F10). No benchmark exists.

## 4. Ranked improvements

| # | Change | Audible benefit | Risk | Effort |
|---|---|---|---|---|
| R1 | Make the chain engage: stop using float sink output. Wrap the chain in one 16-bit-in/16-bit-out `AudioProcessor` that converts to float internally, processes, applies TPDF dither, and outputs 16-bit. Sonic, skip silence and speed keep working. Drop the `setEnableFloatOutput(true)` sink. | Large: first time the designed EQ, de-esser, FIR run at all. | Low-medium: plain 16-bit path is the well-trodden one. Re-test channel layouts (mono). | S-M |
| R2 | Honest settings: processors always present with a runtime bypass (no restart), live "Active / not active and why" line in Settings and in the diagnostics export; reword "32-bit float" badge to "32-bit float processing". | Medium: no more silent no-ops. | Low | S |
| R3 | Loudness normalisation: read ReplayGain/R128 tags when present, otherwise measure integrated loudness on the fly and apply a slow gain to a target (about -18 to -16 LUFS for speech, to be confirmed by ear), before the limiter. | Large for multi-book listening. | Medium: wrong target or fast gain moves sound unnatural. | M |
| R4 | Replace the tanh clipper with a lookahead true-peak limiter (about 1.5 ms lookahead, ceiling -1 dBFS, program-dependent release). Add output headroom stage. | Medium on hot masters, otherwise none. | Low | S-M |
| R5 | Retire or reduce the stock-effects path once R1 lands. Keep it only as a fallback when the chain fails to load. Lower the 3.6 kHz boost, and never run both EQs. | Medium: removes harshness and OEM variance. | Low | S |
| R6 | Level-relative de-esser threshold (detector relative to a slow speech-level estimate); link channels. | Medium for sibilant narrators. | Low-medium | S |
| R7 | A/B the time-stretch: Sonic (current) vs a higher-quality library (for example Signalsmith Stretch or Rubber Band; licences and APK size to check) on the same clips at 1.25, 1.5, 2.0x. Build only if Luke hears a clear win. | Unknown until listened. | Medium: native dependency, CPU, licence. | M-L |
| R8 | Neural isolator: expose attenuation limit and dry mix (start about 12-18 dB max, 70/30), remove allocations from the hop loop, add a benchmark and auto-disable above a speed or when `msPerHop` is too high. Positioned as a tool for noisy old recordings, not default. | Large on noisy sources, negative on clean ones if too strong. | Medium | M |
| R9 | Resampler: Kaiser window (more stopband), primitive arrays instead of boxing. | Small. | Low | S |
| R10 | Re-evaluate output profile and buffer size live when earbuds connect. | Small. | Low | S |
| R11 | Skip silence: custom threshold relative to the measured noise floor (custom `SilenceSkippingAudioProcessor` parameters; the constructor accepts a threshold). | Medium for noisy books. | Low | S |
| R12 | Source-aware processing: measure bandwidth and bitrate and choose whether to apply the top-end shaping. | Small-medium. | Medium | M |

Suggested order: R1 + R2 first (they make everything else testable), then R4 and R3, then R6, R5, R11, then R8 and R7 after listening.

## 5. Test plan

### 5.1 Objective, in CI where possible (JVM, synthetic and recorded speech fixtures, no device)
1. Engagement test (new, would have caught F1): build the real `DefaultAudioSink` processing pipeline with the production processor list, feed 16-bit PCM, assert the output differs from a bypass render and that `PureVoiceState.badge` is set. Add a speed 1.5x case asserting duration ratio about 1/1.5 and unchanged pitch within 1 percent.
2. Clipping and headroom: render speech at -3, -1 and 0 dBFS peak plus a white-noise burst; assert the 16-bit output has zero samples at full scale and sample peak at or below -1 dBFS.
3. THD: 1 kHz sine at -20 and -6 dBFS through the chain with Pure Voice on, FFT harmonics; report THD+N, target below -60 dB at -20 dBFS (0.1 percent). Record the figure rather than assuming it.
4. Frequency response: impulse response of each profile (Speaker, Earbud) against the design table (formant +6.5 dB at 1.8-3.4 kHz, etc.); assert within 0.5 dB, and linear-phase symmetry (already tested for the FIR).
5. Loudness (after R3): BS.1770 integrated loudness of three fixtures with different native levels; assert output spread within 1 LU of target.
6. Resampler: 44.1 -> 48 kHz sine sweep, assert image/alias components below -70 dB (after R9) and no gain error above 0.2 dB up to 18 kHz.
7. De-esser (after R6): sibilant fixture at two input levels; assert similar reduction in the 5-8 kHz band at both.

### 5.2 Objective, on device (instrumented test or debug screen)
8. CPU per second of audio for each stage at 1x, 2x, 3x; `msPerHop` for the isolator at 1x and 2x on Luke's phone. Pass: under 40 percent of one core at 2x with everything on, isolator under 5 ms per hop at 2x.
9. Underruns: log `onAudioUnderrun` events during a 30 minute run at 2x on speaker and Bluetooth; target zero.
10. Battery: one hour screen-off playback, chain off vs on, from `dumpsys batterystats`; record the delta.
11. Toggle clicks: record the output while flipping Pure Voice and capture any step greater than -60 dBFS.

### 5.3 Listening checklist for Luke
Use three books: (a) clean studio recording, (b) older or noisy recording, (c) low-bitrate mono. For each, test speaker and earbuds (and Bluetooth if used), at 1.0x, 1.5x, 2.0x. Switch Pure Voice off/on at the same spot (replay the same 20 seconds). Score each 1-5 (5 = best) or write a word:

| Item | What to listen for |
|---|---|
| Clarity | Can you follow words at low volume? |
| Harshness | Sharp "s" and "t", ear fatigue after 10 minutes |
| Sibilance | Whistly "s" sounds |
| Warmth/boom | Chesty, muddy or boomy voice |
| Naturalness | Does it still sound like a person, not "processed"? |
| Noise | Hiss or background gone? Any "watery" or underwater sound (isolator) |
| Pumping | Volume dipping and rising around breaths |
| Level | Same loudness between chapters and between books |
| Speed quality | Warble, echo, or choppy consonants at 1.5x and 2x |
| Pauses | Skip silence: pauses feel natural or rushed? |
| Clicks | Any pops when toggling, seeking or chapter change |
| Battery/heat | Phone warm after 30 minutes? |

## 6. Open questions for Luke
- Which improvements to build first (suggested: R1+R2, then R4, R3).
- Devices and outputs you actually use (phone model, earbuds or speaker, Bluetooth codec if known) so the listening checklist matches reality.
- A few real files you care about (even 30 seconds each) would let me build fixtures; none are in the repo.

## 7. Confidence audit
- Reasoning chain: diagnostics said chain and isolator inactive -> read how the service builds the sink -> read Media3 1.5.1 `DefaultAudioSink.configure` -> custom processors are omitted in float mode and return `NOT_SET` for 16-bit -> chain cannot engage; same code in later versions.
- Evidence quality: Strong for F1, F2 (source read), Moderate for F4-F9 (code read, audible effects inferred), Weak for F11-F14 (arithmetic and general DSP knowledge, no measurements).
- Biggest confidence limiter: nothing has been run or heard on a device; decoder output format (float vs 16-bit) per file is unknown.
- External verification target: add the R1 engagement test and one log line of the real sink input/output encoding on Luke's phone, to confirm F1 and F2 empirically.
- This may be outdated: Media3 versions after 1.8.0 were not read beyond `main` on 2026-12-13.
