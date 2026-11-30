# Voting Card: Torio Pure Audio & Studio DSP Suite (Phase 5)
- [ ] **Option A [RECOMMENDED]**: 32-bit float pipeline (built) + neural isolator (built) + harmonic exciter + chest-warmth tracker + 5-band linear-phase EQ + de-esser + speaker/Bluetooth output profiles + Pure Voice pill with crossfade + quality badge
- [ ] **Option B**: Basic equalizer only (no exciter, no output profiles)

Already built in Phases 3 and 4: float chain, HPF, de-esser, 2.5 kHz linear-phase FIR, soft limiter, DeepFilterNet3 C++ isolator.
Risks if A: latency is 40-70 ms, not < 15 ms [ESTABLISHED, model look-ahead]; NNAPI/Vulkan speed unmeasured [UNKNOWN]; the active Bluetooth codec cannot be read or set by an app [UNCERTAIN, verify]; exciter output is synthesised, not recovered detail; nothing is device-tested.
