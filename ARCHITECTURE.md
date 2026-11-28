# Torio architecture (Phase 2)
- `audio/M4bChapterParser` pure Kotlin: `chpl` and QuickTime text-track (`stbl`) chapters, MP3-folder timeline, CUE. Used by `PlayerConnection.open` (local files only).
- `audio/seek/UndoJumpController` 50-entry jump stack; `audio/AutoRewind` pause-length rewind; `audio/dsp/SleepTimer` fade + shake detector. Service wiring in `player/Media3AudioService`.
- `sync/AudiobookshelfSyncManager` decorates `LocalSyncRepository`; Room remains source of truth.

## Audiobookshelf contract (REST; recalled from ABS API docs, NOT tested against a server)
- Auth: `Authorization: Bearer <token>` from Settings (`absUrl`, `absToken`).
- Find item: `GET /api/libraries` -> first `mediaType=book` library with a hit on `GET /api/libraries/{id}/search?q=<title>` -> `book[0].libraryItem.id`; cached per book in Settings.
- Pull on book open: `GET /api/me/progress/{itemId}` -> `{currentTime(s), duration(s), isFinished, lastUpdate(ms)}`; 404 = none.
- Push every 15 s while dirty: `PATCH /api/me/progress/{itemId}` `{currentTime, duration, progress, isFinished}`.
- Conflict: newest `updatedAt` wins; tie -> larger position. Remote positions map to track + offset only when all track durations are known.
- Offline: pushes stay queued in memory and `pendingChanges(absLastSync)` replays after restart.
