# SPEC: Torio (com.fitzy.torio)
Android audiobook player: TorBox/AIOStreams search, stream/download, DSP voice clarity, Room-backed progress/library, SyncRepository hook for Phase 2 Windows sync.

## Vote
- [x] Option A: Full Native Torio Engine (v0.1-0.3)
- [ ] Option B: Basic Audio Player Wrapper

## Phase 2 vote (Option A chosen)
- [x] Option A: Incremental Spec-Kit upgrade (chapters, spoken-word DSP, Undo Jump, Audiobookshelf sync)
- [ ] Option B: Basic ExoPlayer setup only

## Phase 2 user stories and acceptance criteria (draft, applies if Option A wins)
### US-1 Chapters
- Given a single-file M4B with a `chpl` atom, When it loads, Then the player lists every chapter with title and start time.
- Given an MP3 folder with a `.cue` file, When it loads, Then chapters follow the CUE INDEX 01 times on one continuous timeline.
- Given an MP3 folder without a CUE, When it loads, Then each file is one chapter and the seek bar spans the whole book.
- Given a file with no chapter data, When it loads, Then the player works as today (no error).
### US-2 Spoken-word DSP
- Given Voice boost is on, When audio plays, Then a ~2.5 kHz band is lifted up to +6.5 dB with compression, with no clipping.
- Given Skip silence is on, When audio stays below -40 dB, Then that gap is skipped.
- Given playback was paused, When resumed, Then it rewinds 2s (<1 min), 10s (<1 h), 20s (<12 h), 30s (longer).
- Given a sleep timer, When 60s remain, Then volume fades to silence; Given the device is shaken within the fade, Then the timer resets.
### US-3 Scrub protection
- Given a seek larger than 5s, When it completes, Then a 1-tap "Undo Jump" pill appears and returns to the previous position.
- Given more than 50 jumps, When another occurs, Then the oldest is dropped.
- Given the scrubber toggle, When switched, Then it shows chapter-only or whole-book range.
### US-4 Audiobookshelf sync
- Given a configured server, When a book plays, Then position, chapter and progress are sent every 15s.
- Given no network, When playback continues, Then updates queue locally and flush on reconnect.
- Given server and device disagree, When opening a book, Then the newest update wins.

## Open decisions
- Decided by default (user did not answer): ABS sync uses REST `/api/me/progress`, not a WebSocket. Encrypted Room (SQLCipher) deferred. Revisit on request.
- New code uses packages `audio/` and `sync/` as requested; existing code lives in `player/`.

## Phase 3 vote (pending)
- [ ] Option A: Ultimate Audiobook Suite (studio DSP, neural isolator, TorBox multi-query + cache, FLA scraper, 0-100 ranker, ABS WebSocket sync)
- [ ] Option B: Basic audio player view only

## Phase 3 user stories (draft, applies if Option A wins; builds on Phase 2 US-1..US-4)
### US-5 Studio voice chain
- Given Studio DSP is on, When audio plays, Then processing runs in 32-bit float at 48 kHz and output never clips.
- Given sibilant peaks at 5-8 kHz, When they exceed the de-esser threshold, Then they are reduced before the formant boost is applied.
- Given the 2.5 kHz formant boost is set to +12 dB, When a sine sweep is played, Then group delay is constant (linear phase).
- Given content below 80 Hz, When played, Then it is attenuated by at least 12 dB.
- Given the ONNX model fails to load or runs too slowly, When playback starts, Then audio plays unprocessed and the UI says why.
### US-6 Neural voice isolation
- Given Isolate voice (neural) is on, When music plays under speech, Then the music is reduced and speech stays intelligible (measured on a fixture clip).
- Given 50% Hann overlap-add, When the model is bypassed, Then output equals input within -90 dB (no flanging).
- Given the isolator is on, When running, Then total latency is about 40-70 ms (look-ahead of the model; < 15 ms is not achievable) and ONNX ms per 10 ms hop is readable for diagnostics.
### US-7 Multi-source search + ranking
- Given a title and author, When searching, Then three TorBox queries (Title Author, Title Unabridged, ASIN/ISBN) run in parallel and merge by hash.
- Given merged hashes, When checked against TorBox cache, Then cached results are flagged Instant.
- Given results, When ranked, Then each gets 0-100 (cache 35, M4B with chapters 25, metadata/duration 20, bitrate 10, seeders/direct 10), best first.
- Given two releases of one book, When listed, Then they sit under one collapsible header.
- Given fulllengthaudiobooks.com is unreachable or changes layout, When searching, Then an error row appears and other sources still show.
### US-8 Audiobookshelf WebSocket sync
- Given a configured server, When a book plays, Then position, chapter and progress sync every 15 s over the ABS socket, falling back to REST if it drops.
- Given offline play, When the network returns, Then queued updates flush and newest wins.
- Given SQLCipher is adopted, When the app restarts, Then the library opens with the stored key; otherwise Room stays plain (decision pending).
### US-9 Diagnostics
- Given diagnostics logging is OFF (default), When the app runs, Then no log file is written.
- Given the user taps Export Diagnostic Package, When it completes, Then one .txt holds device info, state, and timestamped errors with keys/cookies shown as [REDACTED].

## Phase 4 vote (pending)
- [x] Option A (voted): Direct magnet engine (user-supplied magnets/.torrent, sequential streaming, localhost range proxy) + library ingestion into `Audiobooks/` + LibriVox / Internet Archive catalogue sources
- [ ] Option B: Keep TorBox-only streaming/downloading (no change)

## Phase 4 user stories (draft, applies if Option A wins)
### US-10 Magnet streaming
- Given a magnet link or .torrent file the user supplies, When they tap Stream, Then playback starts once the first pieces arrive while the rest keeps downloading in order.
- Given streaming is active, When the network is scanned, Then Torio exposes no listening HTTP port for it (in-process data source).
- Given the user taps Stop, When the session ends, Then no seeding continues unless Settings allows it.
### US-11 Library ingestion
- Given a magnet is added, When it is saved, Then audio files sit under `filesDir/Audiobooks/<hash>/` and book + track rows are in Room; chapters come from the existing parser once the file is local.
- Given the same book already exists, When ingestion runs, Then it updates the row; progress is untouched.
### US-12 Open-licence catalogues
- Given a search, When LibriVox or Internet Archive return public-domain audio, Then results show direct MP3/M4B links and cover art through the same ranker.
- Given a catalogue is down, When searching, Then an error row appears and other sources still show.

## Phase 5 vote (Option A chosen)
- [x] Option A: Pure Audio Suite (harmonic exciter, chest-warmth tracker, 5-band linear-phase EQ up to +12 dB, speaker/Bluetooth output profiles, Pure Voice pill with crossfade, quality badge)
- [ ] Option B: Basic equalizer only (no exciter, no profiles)

## Phase 5 user stories (draft, applies if Option A wins; builds on US-5, US-6)
### US-13 Harmonic exciter
- Given the exciter is on, When a 8 kHz-lowpassed clip plays, Then energy above 8 kHz rises (2nd/3rd harmonics) by at most 6 dB relative to input and output never clips.
- Given the exciter is off, When audio plays, Then output equals the chain without the stage (bit-exact in a test).
### US-14 Warmth tracker + 5-band EQ
- Given a voiced tone at 150 Hz, When it plays, Then the 120-250 Hz gain follows it; given silence or noise, Then gain returns to the static value within 500 ms.
- Given the formant boost is set to +12 dB, When a sweep plays, Then group delay stays constant and output stays under 0 dBFS.
### US-15 Output profile
- Given the built-in speaker is the output, When playback starts, Then the Speaker profile is active; given a Bluetooth A2DP/LE device, Then the Earbud profile is active, and it switches within 1 s of the device changing, with no audible click.
- Given the Earbud profile, When a mono clip plays, Then the stereo widening leaves it unchanged (mono-safe).
- Given the Bluetooth codec cannot be read, When the badge shows, Then it names the output type only, not a codec.
### US-16 Pure Voice pill + badge
- Given the player is open, When the user taps "Pure Voice", Then isolation and the chain toggle with a 20-50 ms crossfade and the state is saved.
- Given the chain is active, When the badge shows, Then it reads the real format (for example `32-bit float | 48 kHz`), and "unprocessed" with a reason when the chain failed or is off.
- Phase 5 caveats: < 15 ms latency is not achievable (40-70 ms); NNAPI/Vulkan is unmeasured; 96 kHz and codec selection are out of scope.

## Phase 6 (production hardening; brief given directly, no vote) - decisions made by default, revisit on request
- Database file is `torio.db` (not `torio_db`); `TorioDatabase` lives in `data/Db.kt` and stays there (no new file).
- SQLCipher artifact is `net.zetetic:sqlcipher-android` (the brief's `android-database-sqlcipher` is the older, deprecated line) with `SupportOpenHelperFactory`. Key: random 32 bytes held in `EncryptedSharedPreferences` (Keystore master key).
- No loopback proxy: Phase 4 chose an in-process data source (no listening port, US-10). `StreamChapterParser` reads through `TorrentDataSource` ranges instead.
- Logging uses Timber (new dependency), buffer off by default.
- ABS socket: Socket.IO v4 over OkHttp WebSocket for incoming events; progress PUSH stays on REST every 10 s (the socket is not known to accept progress writes [UNCERTAIN]); "external pause/seek events" are not an ABS feature as far as known [UNCERTAIN], so only progress/session events from other clients are handled.
- Bluetooth A2DP codec status is not readable by apps [UNCERTAIN]; the export lists output device types only.
- Search groups are by provider (AudioBookBay, Full Length Audiobooks, TorBox cache); UI lives in `ui/Screens.kt` (no `ui/search/` split).

## Phase 6 user stories
### US-17 Encrypted database
- Given an existing plain `torio.db`, When the app first launches after update, Then every book, track and progress row is copied into an encrypted DB, row counts match, and the plain file is deleted only after the check passes.
- Given the migration fails or counts differ, When the app starts, Then the plain DB stays in use and the error is logged (no data loss).
- Given a fresh install, When the app starts, Then the DB is created encrypted and the key is never written to logs.
### US-18 Collapsible search groups
- Given results from several providers, When shown, Then each provider has a header with its count; tapping toggles its rows with no animation; state lasts for the session.
### US-19 Streaming M4B chapters
- Given a magnet-streamed single M4B, When enough of `moov` has downloaded, Then chapters appear in the player before the download finishes; if `moov` is at the end and not yet present, chapters appear once it is.
### US-20 ABS socket
- Given a configured server, When playback runs, Then progress is pushed every 10 s over REST and `user_item_progress_updated` events from other devices update the local position when newer.
- Given the socket drops, When it reconnects, Then it backs off and sync continues over REST meanwhile.
### US-21 Diagnostics (completes US-9)
- Given logging is OFF (default), When the app runs, Then Timber plants no tree and nothing is buffered.
- Given the user taps Export, When it finishes, Then a zip in external cache holds device info, the redacted log, DSP/isolator/stream status and a DB integrity result, with keys, tokens, hashes and file paths redacted.

## Phase 6 status (logic unit-tested; none of it device-tested)
- [x] US-17 encrypted DB: code + file-state tests; the SQLCipher export itself has not run on a device (falls back to the plain DB on any error)
- [x] US-18 collapsible groups (grouping tested; instant toggle, per-session state)
- [x] US-19 streaming M4B chapters (tested with a fake piece source; moov-at-end waits for those pieces)
- [x] US-20 ABS socket listener + 10 s REST push (frame parsing tested; not run against a real server)
- [x] US-21 diagnostics export (redactor tested; export not run on a device)
- Deviations: ABS remote pause/seek events and socket-side progress push are not implemented (not known to exist in ABS); the player is not moved when another device updates progress; Bluetooth codec status is not collectable; one-line Timber calls exist only where added (log is mostly empty until more code logs through Timber).

## Phase 7 vote (Black & Gold UI; docs/mockup only, no code yet)
- [ ] Option A: Sleek Black & Gold bento (obsidian canvas, champagne gold, glass cards, dual-timeline scrubber, Voice Boost + Undo Jump pills, 44 dp targets, 8 dp grid, 0 ms navigation)
- [ ] Option B: Material 3 dynamic colour (system adaptive)

## Phase 7 user stories (draft, applies if Option A wins)
### US-22 Theme
- Given any screen, When drawn, Then colours come from theme tokens (Jet #05070A, Obsidian #0B0E14, Gold #D4AF37/#FFD700, glass 75%, gold edge 20%) and no screen holds a hex literal.
- Given a launcher icon, When installed, Then it is the supplied black/gold art with the "Grok" watermark cropped out.
### US-23 Player HUD
- Given a book plays, When the player opens, Then artwork has a gold halo, the scrubber toggles Chapter / Whole book, and every control is >= 44 dp.
- Given Voice Boost is tapped, Then the narrator boost toggles in one tap (value unchanged from Settings, default +3.5 dB).
- Given a seek > 5 s, Then Undo Jump shows 8 s (existing US-3; the brief's 5 s is not adopted unless you say so).
### US-24 Library bento
- Given a current book, When the library opens, Then it is the large hero card with progress %, time left and sync badge; filters are All Books / Downloaded / In Progress / Finished.
### US-25 Search
- Given results, Then provider filter badges and a 0-100 score badge show; groups stay collapsible (US-18).
### US-26 Audio settings
- Given Settings is open, Then a live 5-band spectrum runs; when closed, no FFT runs. Voice boost slider 0-12 dB, skip-silence toggle, ABS status badge.
### US-27 Adaptive + motion
- Given a Fold or tablet width (>= 600 dp), Then the layout uses two panes; given tab switches, Then there is no animation.

## Phase 7 decisions by default (user may override)
- Boost stays +3.5 dB (shipped value) not +6.5; undo 8 s not 5 s; speed max 3.5x not 3.0x; no live backdrop blur (not in Compose); the four requested UI files are created by splitting `Screens.kt`; spectrum is a new AudioProcessor active only while Settings is open [UNCERTAIN: CPU cost unmeasured].
- Model routing (opusplan / Haiku) is not settable from this session; Stop hook and deny rules already exist in `.claude/settings.json` (the brief's `| head || exit 2` form never fails, so the existing form is kept).

## Phase 7 revision
- User rejected the glass/monospace Black & Gold card. New vote: 1 Editorial Library (rec), 2 Cinematic Cover, 3 Quiet Matte, 4 Vinyl & Brass; no monospace fonts. US-22..US-27 apply with the chosen style; badges become dots + plain text.

## Phase 7 status
- All four styles built as user-selectable themes in Settings (colour, shape, title font only). User chose "build all 4" instead of voting one.
