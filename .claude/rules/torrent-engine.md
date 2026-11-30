---
paths:
  - "app/src/main/java/com/fitzy/torio/torrent/**"
  - "app/src/main/java/com/fitzy/torio/player/DownloadWorker.kt"
---
# Torrent engine rules (Phase 4, Option A)
- Input is a `magnet:` link or `.torrent` file the user supplies, or a result from a catalogue Torio already lists. The engine adds no search index and no scraper of its own.
- Pieces download sequentially (head first) so audio streams while the rest continues; playback reads the downloading file through the in-process `TorrentDataSource` (`torrent://hash/file?m=magnet`), so no network port is ever opened.
- One session, owned by a foreground service with a notification and a Stop action. No background seeding unless the user turns it on in Settings; default is stop at 100%.
- Data lives in app-scoped `filesDir/Audiobooks/<hash>/`; `BookRepository.saveSource` inserts the book and tracks into Room, `DownloadWorker` sets `localPath` when a file completes. No separate repository class. Progress still goes through `ProgressDao` only (every 3 s).
- Seeding stops when a torrent finishes unless Settings "Keep seeding" is on; files stay on disk.
- Chapters reuse `audio/M4bChapterParser` (`chpl`, QuickTime text track, CUE). No second parser.
- Streamed books use the same player, Undo Jump, auto-rewind and DSP chain as every other source; no engine-specific audio code.
- Settings holds any tracker/port options. Never log magnet hashes with user identifiers, keys or IPs; diagnostics export redacts them.
- Anything cross-device still goes through `SyncRepository`.
- Every bug fix starts with a failing test in `app/src/test/`; native or network code gets a fake behind an interface so it tests on the JVM.
