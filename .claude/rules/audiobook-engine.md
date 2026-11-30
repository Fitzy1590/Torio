---
paths:
  - "app/src/main/java/com/fitzy/torio/audio/**"
  - "app/src/main/java/com/fitzy/torio/sync/**"
  - "app/src/main/java/com/fitzy/torio/player/**"
---
# Audiobook engine rules
- One ExoPlayer, owned by `Media3AudioService`. New engine code (chapters, undo jump, DSP) hangs off it; never create a second player.
- Chapters: single-file M4B -> parse `chpl` (and QuickTime text-track chapters via `stbl`) into `List<Chapter(startMs, title)>`. Multi-file MP3 folder -> one virtual timeline = cumulative track durations; honour `.cue` INDEX 01 when present. Parser is pure Kotlin (no Android types) so it unit-tests on the JVM.
- Position is always stored as exact ms against the whole book. Chapter-relative values are derived, never stored.
- Progress writes go through `ProgressDao` only (every 3s). Undo Jump history (max 50) is in-memory plus last entry persisted; it must not write progress itself.
- Seeks > 5s (scrubber, chapter jump, skip) push the previous position onto the jump stack; auto-rewind and normal playback do not.
- Smart auto-rewind: pause < 1 min -> 2s; < 1 h -> 10s; < 12 h -> 20s; longer -> 30s. Never rewind past a chapter start unless already within 2s of it.
- Audiobookshelf: all network calls go through `SyncRepository`; the ABS implementation lives in `sync/` and is an additional implementation, not a replacement of `LocalSyncRepository`. Server URL + token live in `Settings` only, never logged.
- ABS contract (verify against the server before relying on it): `PATCH /api/me/progress/{libraryItemId}` every 10s (REST); Socket.IO `user_item_progress_updated` events from other devices update Room only (see `sync/AudiobookshelfWebSocketClient`); local queue when offline, flushed on reconnect; newest `lastUpdate` wins, tie -> larger `currentTime`.
- Every bug fix starts with a failing test in `app/src/test/`.
