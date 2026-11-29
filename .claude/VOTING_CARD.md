# Voting Card: Torio Ultimate Suite Architecture (Phase 3)
- [ ] **Option A [RECOMMENDED]**: Studio 32-bit float DSP + DeepFilterNet3 STFT OLA isolator (native) + de-esser, chest warmth, linear-phase EQ + TorBox multi-query & cache check + Full Length Audiobooks scraper + 0-100 ranker + M4B chapter engine + Undo Jump + Audiobookshelf sync + Gradle check hook
- [ ] **Option B**: Basic audio player view only (already present)

Risks if A: DeepFilterNet3 on-device latency (< 15 ms) unverified; NNAPI covers only some ONNX ops and ONNX Runtime has no official Vulkan backend on Android [UNCERTAIN]; scraper breaks if the site layout changes; `./gradlew check` currently fails on 48 old lint errors; SQLCipher and WebSocket are still open decisions.
