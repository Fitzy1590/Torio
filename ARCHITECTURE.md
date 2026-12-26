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

## Phase 3 plan (not built)
- `audio/dsp/StudioAudioDSPChain` Media3 `AudioProcessor` chain, float PCM, 48 kHz. Buffers: 480-sample hop (10 ms) at 48 kHz.
- Native `voice_isolation_jni.cpp` (NDK + ONNX Runtime Mobile AAR): preallocated float buffers (window 960, hop 480, one in/out ring each), no heap use on the audio thread; Kotlin owns lifecycle, C++ owns buffers; pass-through on failure.
- Latency (measured design, not device): DeepFilterNet3 needs 2 hops of look-ahead; with block=4 the output lags input by (4+2+1) hops = about 70 ms (block=1: 40 ms). The < 15 ms goal is not reachable with this model; audiobooks are not live, so only start-up and seek-resume are delayed.
- Built: `Resample48kProcessor` (SincResampler) -> `NeuralVoiceIsolatorProcessor` (JNI `libtorio_dfn.so`, one `DfnEngine` per channel, ONNX Runtime 1.22 CPU) -> `StudioAudioDSPChain`. All opt-in via Settings; arm64-v8a only. Models: 3 stateful ONNX files (8.6 MB) in assets; ORT adds about 18 MB to the APK.
- Memory: engine allocates per block (small tensors) and holds about 40 KB of spec ring + 256-float GRU states x5; no allocation on the Kotlin side beyond growable scratch arrays.
- `search/` providers share `interface SearchProvider { suspend fun search(q: Query): List<SourceResult> }`: `TorboxSearchProvider` (3 queries + checkcache), `FullLengthAudiobooksScraper` (Jsoup). `SearchRanker` merges, dedupes by hash, scores 0-100.
- Sync stays behind `SyncRepository`; a WebSocket transport would be a second `AudiobookshelfSyncManager` transport with REST fallback.

## Module map and state (2026-12-24)
- `TorioApp.container` (manual DI): Room DB (SQLCipher via `data/DbCipher`), `Settings` (SharedPreferences), one OkHttp client, `SyncRepository`, torrent engine, download percentages.
- UI state: `ui/TorioViewModel` flows (search, books, progress, update). Player state: `player/PlayerConnection.ui` only.
- Player: `Media3AudioService` owns the one ExoPlayer and writes progress every 3 s. The UI talks to it through a `MediaController` plus `torio.*` session commands (dsp, isolate, silence, sleep).
- Network contracts: TorBox `api.torbox.app/v1/api` (`net/Net.kt`), apibay + Knaben indexes, scrapers in `search/`, GitHub releases (`net/Updater`, tag `build-N`).
- Track addresses: `torbox://id/fileId[?u=1]`, `torrent://hash/file?m=magnet`, or a plain URL; `localPath` wins when set.

## Threading and failure rules (2026-12-26)
- Search providers run side by side on their own threads; each failure becomes one message and the others still show.
- Network waits that must not block the UI go through a separate job (`answerWithin`); blocking OkHttp calls ignore coroutine cancellation.
- `TorrentStreamEngine.open` fetches metadata under a per-torrent lock, never the engine lock.
- Audio-thread code reuses its buffers. `SincResampler` still allocates per block (open).
