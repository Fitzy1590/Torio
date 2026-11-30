---
paths:
  - "app/src/main/java/com/fitzy/torio/torrent/**"
  - "app/src/main/java/com/fitzy/torio/data/LibraryRepository.kt"
---
# Torrent engine rules (Phase 4, applies only if Option A wins)
- Input is a `magnet:` link or `.torrent` file the user supplies, or a result from a catalogue Torio already lists. The engine adds no search index and no scraper of its own.
- Pieces download sequentially (head first) so audio streams while the rest continues; playback reads through a localhost-only HTTP range proxy bound to 127.0.0.1, never a public interface.
- One session, owned by a foreground service with a notification and a Stop action. No background seeding unless the user turns it on in Settings; default is stop at 100%.
- Finished books go to app-scoped storage `Audiobooks/` and are inserted through `LibraryRepository` into Room. Progress still goes through `ProgressDao` only (every 3 s).
- Chapters reuse `audio/M4bChapterParser` (`chpl`, QuickTime text track, CUE). No second parser.
- Streamed books use the same player, Undo Jump, auto-rewind and DSP chain as every other source; no engine-specific audio code.
- Settings holds any tracker/port options. Never log magnet hashes with user identifiers, keys or IPs; diagnostics export redacts them.
- Anything cross-device still goes through `SyncRepository`.
- Every bug fix starts with a failing test in `app/src/test/`; native or network code gets a fake behind an interface so it tests on the JVM.
