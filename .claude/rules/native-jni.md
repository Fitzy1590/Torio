---
paths:
  - "app/src/main/cpp/**"
  - "app/src/main/java/com/fitzy/torio/audio/dsp/NativeVoiceIsolator.kt"
---
# Native code rules
- Check `ExceptionCheck()` after array region copies and validate offsets and lengths.
- No C++ exception may cross a `JNIEXPORT` function.
- Audio-thread calls reuse scratch buffers; no per-block allocation.
