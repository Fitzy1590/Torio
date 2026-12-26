# FEATURE_PROGRESS

Status as of 2026-12-13 (`main` at e8511c1). Part 1 is the current status and backlog; the chronological build log from v0.1.0 to Phase 7 is kept unchanged below. Nothing has been verified on a device. See SPEC.md section 7 for the acceptance criteria each backlog item must meet.

## Feature status (grounded in code unless noted)
Legend: done = code exists and builds per the log; unverified = done in code but never run on a device or live site.

| Area | Feature | Status |
|---|---|---|
| Search | TorBox cloud list (torrent + usenet) | done, unverified |
| Search | apibay + Knaben indexes, TorBox cache check ("Instant") | done, response shapes unverified |
| Search | AudiobookBay and Full Length Audiobooks scrapers | done, selectors unverified against live sites |
| Search | Internet Archive / LibriVox | done, unverified |
| Search | Pasted magnet link | done, unverified |
| Search | 0-100 ranker, dedupe by hash, provider groups | done (title-overlap relevance weak, see backlog) |
| Search | Progressive results, free sources without a key, query parsing, relevance floor | planned |
| Library | Hero card, filters, cover tiles, Open Library / iTunes cover lookup | done, unverified |
| Player | Chapters (M4B chpl, CUE, MP3 folder), Undo Jump, auto-rewind, sleep timer, speed 0.5-3.5x | done, unverified |
| Audio | Voice clarity, skip silence, studio chain, Pure Voice pill, neural isolator (off by default) | done, unverified, untuned by ear |
| Audio | Playback loop after Skip silence toggle (3 s back, silence) | open, cause unconfirmed; player/sink/DSP events now go to the diagnostic log (Settings > Diagnostic logging) |
| Streaming | TorBox stream/download, libtorrent magnet streaming, streamed M4B chapters | done, unverified |
| Sync | Audiobookshelf REST push + socket listener | done, not run against a real server |
| Data | SQLCipher migration, diagnostics export | done, unverified on device |
| UI | Themes: Vinyl & Brass (default), Frosted Glass, Tactical Slate, Editorial, Quiet Matte; bundled fonts; adaptive icon | done, build unverified (no SDK in the sandbox that wrote it), not device-tested |
| UI | Screen split, two-pane tablet layout, live spectrum, dual-timeline redesign, in-app licence screen | planned (Phase 7 leftovers) |
| Release | Auto-update from GitHub releases, fixed signing key, CI build | done; release-signed APK not done |

## Code audit (2026-12-22)
Fixed (JVM-tested where pure; nothing device-tested): re-adding a saved book wiped its downloads and durations; progress could be saved under the wrong book when switching; no playback error shown and Play could not retry; whole-book timeline wrong on first play; skip did not cross file boundaries; undo jump and auto-rewind leaked between books; deleting a book did not cancel its download; a slow old search could overwrite a new one; free sources needed a TorBox key; unrelated torrent titles and apostrophes hurt ranking; resampler boxed samples on the audio thread. CI now runs unit tests.

Search diagnostics (AC-S0) built: turn on diagnostic logging, search, export; `log.txt` shows per-provider counts, timings, errors, TorBox replies and the top 10 rows.

Open: the app signing key and its password are committed in this public repo, so anyone can sign an APK that installs over Torio (changing the key forces a reinstall). Magnet metadata fetch holds the torrent engine lock for up to 60 s. Studio chain keeps state across seeks (no `onFlush`). Skip-silence loop still undiagnosed (event logging added). PR #2 looks superseded.

## Second audit (2026-12-24)
Fixed (not device-tested): deleting the playing book left it playing and re-saved its progress; delete had no confirmation; cancelled downloads kept writing; a lost database key could get the encrypted library deleted; quick successive opens could mix two books; one rejected Audiobookshelf push blocked the queue; malformed M4B atom sizes; player controller never released; library card buttons squeezed on narrow phones; screen chrome recomposed twice a second. Search code untouched (other work in progress).

## Skills review (2026-12-25)
Vendored skills in `.claude/skills` and reviewed app code (not search). Fixed, not device-tested: 1.25x played as 1.3x; light system bar icons missing in phone light mode; keyboard could cover Settings fields; other apps could send Torio's private player commands; parallel downloads could lose progress updates; downloads blocked the Default dispatcher; Library tab and Whole book switch reset on rotation.
Also: path-scoped rules for the skills; JNI bridge checks array ranges and no longer allocates scratch buffers per audio block; speed snapping has a unit test.
Security notes, unchanged: API keys are in app-private preferences without encryption; cleartext HTTP stays allowed for self-hosted servers.
Open: database opens (and may migrate) on the main thread at startup; Player screen recomposes twice a second (measure before changing).

## Full audit (2026-12-26)
Fixed, not device-tested: search providers ran one after another; Internet Archive broke on brackets or colons; an unreachable Audiobookshelf server delayed opening books; a magnet metadata fetch froze other torrent work; damaged M4B tables could exhaust memory; scraped non-web links are dropped; studio chain allocated on every block; Settings switches now toggle from the whole row and are labelled for screen readers.
Open: signing key public; skip-silence loop; database opens on the main thread; `SincResampler` allocations; studio chain keeps state across seeks.

## In progress
- Nothing in code. This docs PR sets the spec and backlog for the search and UI/UX improvement work.

## Prioritised backlog
Order is by expected effect on "results are poor", then UI. Each item lists the SPEC.md criteria it must satisfy.

0. Search diagnostics first (AC-S0): the exported log was empty, so nothing about real searches is known yet. Add Timber lines for query variants, per-provider counts/latency/errors and the top 10 scored rows, then have Luke re-export after searching `Dungeon Crawler Carl` and `Assassin's Apprentice by Robin Hobb` (his two named bad searches; they are fixture queries 1 and 2).
0b. Fix add-to-library for TorBox results (P11-P12, AC-S9, AC-S10): first confirm which of P11a-P11e it is from a logged add of a cached result; likely fixes are to surface TorBox `success`/`detail` verbatim, use the id returned by `createtorrent` with `mylist?id=`, read the torrent state, harden the `checkcached` parsing, and show a per-row error. Confirm the cause from the add logs first (AC-S0 now covers add attempts and TorBox responses).
1. Search test harness: saved real provider responses plus a query fixture file and a JVM replay test that prints top-3 and top-10 hit rates. Needs real captures from Luke's device or network (AC-S1, AC-S7). Without it every later change is guesswork.
2. Fix relevance: query parser (title/author split, normalisation), relevance floor, author match in the score, fuzzy duplicate grouping, and stop flattening ranker groups in `BookRepository.search` (AC-S2, AC-S3, AC-S4).
3. Make free sources work without a TorBox key (AC-S5).
4. Run providers concurrently with per-provider timeouts and emit results progressively into `SearchState` (AC-S6).
5. Verify and repair each provider against live responses: AudiobookBay, Full Length Audiobooks, apibay, Knaben, checkcached, Internet Archive; widen Internet Archive beyond LibriVox only if wanted (AC-S7).
6. Richer result rows: cover, author, narrator, length, score with reason, "Instant" and format chips; one primary Play action (AC-S8, AC-U3).
7. Search screen states: recent searches, empty and per-provider error states, filter chips and sort (AC-U4).
8. Split `Screens.kt` by screen with no behaviour change, then tablet two-pane layout (AC-U5, AC-U6).
9. Remove emoji and hex literals from UI code; enforce 44 dp targets (AC-U1, AC-U2).
10. Settings regroup into sections (keys, audio, sync, diagnostics, appearance).
11. Library text search and sort.
12. Player check: whole-book scrubber total vs per-track length (E4), raw release name as title and raw file name as subtitle, monospace Pure Voice pill (E4, E6).
12b. Theme refresh (Luke picked Vinyl & Brass, Frosted Glass, Tactical Slate from `docs/theme-mocks/`): BUILT in code, CI build pending, NOT device-tested. Vinyl & Brass is the default (new installs and unknown stored names). Frosted Glass replaces Cinematic Cover (stored "Cinematic" maps to it). Tactical Slate bundles JetBrains Mono (OFL licence in assets/licenses). Editorial and Matte kept. Not built: AMOLED Black, Material You, Editorial Paper (light theme). Also done with it: Pure Voice pill in body font and theme colours, player subtitle = author + chapter/part (no raw file name), no emoji and no `[brackets]` on search results, voice toggles as chips, theme swatch picker in Settings, speed chips 44 dp. Still open: Glass blur is a blurred cover behind translucent panels (Compose has no backdrop blur), so panels are not truly frosted; whole-book scrubber and release-name title issues (item 12) untouched.
12c. Audio engine review (`docs/AUDIO_REVIEW.md`, docs only, nothing built): the Studio chain, resampler and neural isolator cannot run in the current build because Media3 1.5.1 skips custom processors in float mode and they reject 16-bit input. Backlog, in suggested order: R1 make the chain engage via a 16-bit-in/out processor with float inside and dither; R2 honest settings and live status, no restart; R4 lookahead true-peak limiter; R3 loudness normalisation; R6 level-relative de-esser; R5 retire stock-effects path; R11 skip-silence threshold; R8 isolator attenuation limit, dry mix, no allocations, benchmark; R7 A/B time-stretch libraries; R9 resampler; R10 live output profile; R12 source-aware processing. Test plan and Luke's listening checklist are in the doc. Not device-tested.
12d. BUILT (CI build pending, not device-tested): items R1+R2, R4, R3, R6 from 12c. 16-bit sink with float DSP between `ToFloatProcessor` and `ToInt16DitherProcessor`, live pipeline status, `PeakLimiter`, `LoudnessLeveler` (+ Settings switch), level-relative de-esser/compressor thresholds. Still open: R5, R7-R12.
13. Carry-over from earlier phases, unchanged priority: device-test streaming, sync and DSP; release-signed APK; live spectrum; in-app licence screen.

## Open questions
See SPEC.md section 9 (failing example searches, TorBox-key assumption, theme choice, live page captures).

---

# Build log (v0.1.0 to Phase 7, unchanged)

# FEATURE_PROGRESS
Vote: [x] Option A (Full Native Torio Engine). Build env: ANDROID_HOME=/opt/android, `./gradlew assembleDebug` passes.

## Done (v0.1.0)
- [x] CLAUDE.md, .claude/rules/ui.md, .claude/settings.json, CI workflow (.github/workflows/build-apk.yml)
- [x] Gradle scaffold, manifest, wrapper
- [x] Room: books/tracks/progress; SyncRepository + LocalSyncRepository (Phase 2 hook)
- [x] TorBoxApiClient (cloud list, search API, add magnet, links), AioStreamsClient (Stremio protocol), SourceParser
- [x] Media3AudioService: 96MB RAM buffer, 10-min read-ahead, torbox:// resolving, speed 0.5-3.5 pitch-kept, 3s progress saves
- [x] VoiceDspEnhancer: EQ + compressor/limiter + loudness
- [x] DownloadWorker (offline), BookRepository
- [x] Compose UI: Search + source picker, Library (in progress/downloaded/finished), Player (speed, DSP, chapters), Settings
- [x] Auto-resume on launch

## Done (v0.2.0)
- [x] Search is audio-only: video releases (BluRay/x264/1080p/S01E01...) dropped; needs an audio codec or audiobook wording
- [x] Results ranked by quality: FLAC > M4B > M4A/AAC/Opus/Ogg > MP3, then bitrate, then cached/seeders
- [x] Browse tab: in-app browser for AudiobookBay (address editable in Settings), Full Length Audiobooks, LibriVox, Internet Archive, Loyal Books; logins persist; tapping a magnet adds it to TorBox/Library

## Done (v0.2.1, code-review pass, built locally with SDK 35)
- [x] Progress percent no longer hits 100 early on multi-chapter books (unknown chapter lengths are estimated); finished only on the last track
- [x] Library "In progress" now includes books under 1%
- [x] Search shows real TorBox errors instead of "No results"; network timeouts 15s/45s
- [x] Adding a torrent already in the account but still preparing now waits instead of failing
- [x] Downloads run as a foreground service with a notification (fixes crash on Android 8-11); correct file extensions

## Unverified / next
- [ ] Not tested on a device: needs real TorBox key. AIOStreams search assumes a Stremio-style manifest with search catalogs.
- [x] Cover art + author lookup via Open Library when a book is first streamed/downloaded (shown in player + mini player). Books saved before this need Stream/Download tapped again. Not device-tested.
- [x] AIOStreams removed (Stremio = movies/series, no audiobooks). Replaced by TorBox usenet: cloud usenet list + usenet search + NZB add; tracks use torbox://id/file?u=1
- [x] TorBox's search API (search-api.torbox.app) is dead (NXDOMAIN). Search now = your cloud (torrent + usenet) + free public indexes (Pirate Bay apibay cat 102, Knaben) + TorBox checkcached to mark "Instant". Each source reports its own error on screen.
- [ ] apibay / Knaben / checkcached request + response shapes written from memory, NOT verified or device-tested. Usenet NZB-add path is unused until an NZB source exists.
- [ ] Chapter markers inside single M4B files
- [ ] Release-signed APK (currently debug-signed)
- [x] CI publishes a GitHub release (tag build-N) on every push (tag pushes are blocked in the cloud sandbox)
- [ ] Phase 2: Windows sync implementing SyncRepository

## Done (v0.2.2)
- [x] Library: tapping a book card opens the Player; if it is already loaded it is not reloaded
- [x] Artwork: lookup now tries iTunes audiobooks then Open Library with cleaned title variants (drops "Chapterized", "Easier Listen" etc.); old books without a cover are retried at launch; covers shown on Library cards. Not device-tested.
- [ ] Some sources fail to stream but download fine: on-screen errors seen: "No audio files found in this source" and "TorBox is still preparing". Fix (not device-tested): the wait loop now reads mylist with bypass_cache and the new torrent's id; cloud items are matched by TorBox id, not hash; the "no audio" error now lists the files it saw.

## Done (v0.3.0, auto-update)
- [x] Every build is signed with one fixed key (app/torio-update.keystore, committed on purpose) and versionCode = CI run number
- [x] Release workflow: pushes to main publish the normal "latest" release; other branches publish prereleases only
- [x] On launch the app checks the latest GitHub release (tag build-N), downloads the APK and opens the Android installer (Android always asks you to confirm; first time it also asks to allow installs from Torio)
- [x] Settings: "Auto-update on launch" switch, "Check for updates", "View on GitHub", current build number. Not device-tested.
- Note: builds made before this have a different signing key; uninstall once, then install the first new build. Updates work from then on.

## Fix (cached torrent "still preparing")
- [x] `mylist` now sent with `bypass_cache=true`, so the add-then-wait loop sees the new torrent instead of a stale cached list. Not built here (no Android SDK in this sandbox) and not device-tested.

## Done (player layout + voice clarity + skip silence)
- [x] Player: artwork fills the free space; title, seek bar, controls, speed chips and toggles sit at the bottom (big speed slider removed, chips kept)
- [x] Voice clarity DSP: deeper rumble/mud cut, stronger 1-5 kHz lift, slightly firmer compression and loudness
- [x] "Skip silence" toggle (off by default, saved in Settings, uses ExoPlayer's built-in silence skipping)
- [ ] Not built here (no Android SDK in this sandbox) and not device-tested; CI build will confirm

## Fix (updater said "latest" when build 20 was out)
- [x] Updater now reads the release list (no-cache) instead of /releases/latest, and Settings shows "GitHub latest: build N" so a wrong answer is visible. Not built here; CI will confirm.

## Done (download progress + Add to library)
- [x] Download notification shows a progress bar and percent; Library cards show "Downloading N%" with a progress bar while a download runs (state in `AppContainer.downloads`)
- [x] Search results have an "Add to library" button: saves the book (adds it to TorBox) without streaming or downloading
- [ ] Not built here (no Android SDK in this sandbox) and not device-tested; CI build will confirm

## Phase 2 planning (Phase 1 of the upgrade request)
- [x] Audited CLAUDE.md, SPEC.md, FEATURE_PROGRESS.md, app/build.gradle.kts
- [x] .claude/rules/audiobook-engine.md, SPEC.md Phase 2 stories (Given-When-Then), VOTING_CARD.html, .claude/VOTING_CARD.md
- [ ] Waiting on vote (Option A / B). No code written yet. `./gradlew check --offline` not run (docs-only change).

## Phase 2 (vote: Option A) - built with SDK 35 here
- [x] `audio/M4bChapterParser`: `chpl` + QuickTime text-track chapters, MP3-folder timeline, CUE; wired for local files (single M4B, or CUE beside MP3s); chapter sheet + chapter/whole-book scrubber
- [x] Undo Jump: 50-entry stack, pill for 8 s after seeks > 5 s
- [x] Smart auto-rewind (2s/10s/20s/30s; Settings switch); sleep timer (15-60 min, 60 s fade, shake resets); narrator boost = band nearest 2.5 kHz at +6.5 dB
- [x] Audiobookshelf 2-way sync over REST (15 s heartbeat, pull on open, offline queue); Settings: server + API token
- [x] 12 JUnit tests pass; `./gradlew testDebugUnitTest assembleDebug` passes
- [x] ARCHITECTURE.md, .claude/rules/{audiobook-engine,audio-dsp,ui-hud}.md, settings.json deny rules
- [ ] `./gradlew check` fails on lint: 48 errors already in old code (e.g. Updater.kt getLongVersionCode needs API 28). Not caused by Phase 2; not fixed. Gate used instead: testDebugUnitTest + assembleDebug.
- [ ] Not device-tested. Audiobookshelf endpoints untested against a real server. ABS sync uses REST, not WebSocket.
- [ ] Not done: SQLCipher encrypted Room; custom -40 dB silence threshold (Media3 default detector is used); chapters for streamed (non-downloaded) M4B; embedded chapters only when one local file; undo-jump history not persisted across restarts; opusplan/Haiku model routing (not settable from here)

## Done (voice clarity softened + "Isolate voice" toggle)
- [x] Voice clarity retuned: narrator +3.5 dB (was +6.5), 1-5 kHz +1.5 dB (was +3), air boost removed, compressor 2:1 at -30 dB (was 3.5:1 at -34), loudness +2 dB (was +5). Cause was stacked gains + heavy compression. Not verified by ear.
- [x] Player toggle "Isolate voice": EQ cut <120 Hz and >6 kHz + downward expander (gate -42 dB, 4:1). Ducks quiet music/noise in gaps; it does NOT remove music playing under speech. Independent of Voice clarity. Saved in Settings.
- [ ] True music removal needs an on-device ML separation model (not built). Gate/EQ values need tuning on a device.

## Phase 3 planning (Phase 1 of the Ultimate Suite request)
- [x] Audited CLAUDE.md, SPEC.md, FEATURE_PROGRESS.md, ARCHITECTURE.md, app/build.gradle.kts
- [x] Wrote .claude/rules/search-ranker.md; extended audio-dsp.md; SPEC.md US-5..US-9; ARCHITECTURE.md Phase 3 plan; VOTING_CARD.html and .claude/VOTING_CARD.md
- [ ] Waiting on vote (A / B). No code written. Not done: Stop hook (`./gradlew check` fails on 48 old lint errors), model routing (opusplan/Haiku not settable from this session)

## Phase 3 (vote: Option A) - step 1 done
- [x] `search/SearchRanker` 0-100 (cache 35, M4B 25, metadata+duration 20, bitrate 10, seeders/direct 10), dedupe by hash, group same-title releases; 6 JUnit tests; wired into `BookRepository.search` (3 parallel queries: q, "q Unabridged", ASIN/ISBN only when q is one). `testDebugUnitTest assembleDebug` passes.
- [ ] Not done: collapsible group UI (groups are flattened best-first), FullLengthAudiobooksScraper (Jsoup dep + selectors unverified), StudioAudioDSPChain float path, native DeepFilterNet3 JNI (no NDK in this sandbox, no model file), ABS WebSocket/SQLCipher (defaults kept: REST, plain Room), Stop hook (old lint errors)
- Duration match uses size/bitrate estimate; M4B-with-chapters is proxied by codec == M4B (no file count in SourceResult).

## Phase 3 step 2 (built with SDK 35; tests pass; NOT device-tested)
- [x] `search/FullLengthAudiobooksScraper` (Jsoup 1.18.1): search page -> up to 5 post pages -> MP3/M4B links, author/narrator, cover; new `Provider.FULL_LENGTH`, `SourceResult.parts` (multi-file direct streams become tracks). Errors show as a source error. Selectors are GUESSES and tests use SYNTHETIC HTML: the site is blocked from this sandbox.
- [x] `audio/dsp/StudioVoiceChain` (pure Kotlin float): 4th-order 80 Hz HPF, 180 Hz warmth +2 dB (static), 5-8 kHz de-esser with 1 ms lookahead, 255-tap linear-phase 2.5 kHz FIR (+6.5 dB), soft limiter. 8 JUnit tests on gain, de-essing, no clipping, FIR symmetry.
- [x] `StudioAudioDSPChain` Media3 AudioProcessor + float AudioSink, behind Settings switch "Studio voice chain" (default OFF; applies after app restart). Latency about 130 samples (2.7 ms) at 48 kHz.
- [ ] Not done: 48 kHz resample (the sink resamples to the device rate), +12 dB range, dynamic fundamental tracking, 5-band dynamic EQ, native DeepFilterNet3 (no NDK/model), collapsible result groups, badge colours, Stop hook

## Lint fixed; Stop hook on
- [x] `./gradlew check --offline` passes (was 81 lint errors). DynamicsProcessing code marked `@RequiresApi(28)` + SDK guard; Updater uses `PackageInfoCompat`; lint check `UnsafeOptInUsageError` disabled in `app/build.gradle.kts` (Media3 @UnstableApi opt-ins in Kotlin are invisible to lint).
- [x] `.claude/settings.json` Stop hook runs `./gradlew check --offline`; on failure it prints the first 50 lines and exits 2 (the original `| head || exit 2` never fails, since the pipe returns head's status).

## Phase 3 step 3: native neural isolator (built; NOT run on a device)
- [x] `app/src/main/cpp`: C++17 port of the DeepFilterNet3 streaming pipeline (libDF lib.rs/tract.rs: Vorbis-window STFT 960/480, ERB + unit-norm features, ERB mask + deep filter order 5, lsnr stage gating) on ONNX Runtime 1.22; JNI bridge; CMake; NDK 27.2 + CMake 3.22.1; arm64-v8a only; 16 KB page aligned.
- [x] Models: official DFN3 ONNX, rewritten by `tools/dfn/make_stateful.py` (GRU states + causal-conv history as I/O) so any block size is exact. Found the stock models are NOT chunk-safe: block runs with warm-up gave SI-SDR 3 dB vs 7 dB full on the synthetic clip, hence the rewrite.
- [x] Proof: `tools/dfn/run_host_test.sh` (numpy reference vs C++ with random chunk sizes, block 1 and 4): error -103 dB, same sample count. Reference on a synthetic voice+music+noise clip: SI-SDR 2.0 -> 7.1 dB (synthetic, not real speech).
- [x] Kotlin: `SincResampler` (+5 tests), `Resample48kProcessor`, `NeuralVoiceIsolatorProcessor`, `NativeVoiceIsolator`; Settings switch "Neural voice isolation" (off by default, restart app). JNI symbols and APK contents checked. `./gradlew check` passes.
- [ ] Unverified: runs on a real phone (speed: host x86 is 0.4-0.9 ms per 10 ms hop; ARM unknown), JNI load at runtime, real speech quality, NNAPI/GPU (CPU only; NNAPI would need the GRU ops supported), battery. Latency is 40-70 ms, not < 15 ms (model look-ahead). Stereo = two independent engines (2x CPU). APK grows about 30 MB.
- [ ] CI: build-apk.yml was not edited; the Gradle build downloads NDK/CMake if the CI image lacks them and licences are accepted. Check the next CI run.

## Done (listened %, AudiobookBay search, library art, Browse removed)
- [x] Library cards and Player show "N% listened" (Player: % of whole book)
- [x] Search now scrapes AudiobookBay (address from Settings) alongside Full Length Audiobooks; ABB hashes get the TorBox cache check and go through SearchRanker with everything else
- [x] Library/Player artwork uses ContentScale.Fit (uncropped); library thumbnail 104dp
- [x] Browse tab removed (search covers ABB + FLA)
- [ ] ABB/FLA CSS selectors are unverified against the live sites; not device-tested. `assembleDebug` passes.

## Build env fix (cloud sandbox)
- [x] `settings.gradle.kts` lists Google's Maven Central mirror (maven-central.storage-download.googleapis.com) before `mavenCentral()`: Maven Central returned random 404s through the sandbox proxy and Gradle cached them. `./gradlew assembleDebug` and `check` (online and `--offline`) pass with SDK 35.
- [x] Default cloud environment now has a setup script that installs SDK 35 + build-tools 35.0.0 and writes `local.properties`. Not yet proven on a fresh container.
- Note: `AudiobookBayScraper` / `FullLengthAudiobooksScraper` already exist from earlier phases. Mirror rotation and Cloudflare/anti-bot header injection for them were requested and declined; not built.

## Phase 4 planning (docs only, no code)
- [x] `.claude/rules/torrent-engine.md`, SPEC.md Phase 4 stories (US-10..US-12), `VOTING_CARD.html` + `.claude/VOTING_CARD.md`
- [ ] Waiting on vote (A / B). Not done: model routing (opusplan/Haiku not settable from here)

## Phase 4 (vote: Option A) - built with SDK 35; unit tests + `check` pass; NOT device-tested
- [x] `torrent/`: `TorrentStreamEngine` (libtorrent4j 2.1.0-39, arm64; sequential download, audio files only, cached .torrent so restarts need no metadata fetch), `TorrentDataSource` + `RoutingDataSource` (Media3 reads `torrent://hash/file?m=magnet` straight from the downloading file, waits per piece, in-process, no port), `TorrentUri`/`PieceMath` pure helpers (7 JUnit tests)
- [x] Paste a `magnet:` link into Search: one "Your magnet (direct)" row; Stream / Download / Add to library work. `DownloadWorker` handles `torrent://` tracks and sets `localPath` when complete; Delete removes the torrent and its data. Settings: "Keep seeding magnet downloads" (off: finished torrents leave the session)
- [x] `search/InternetArchiveClient`: LibriVox collection, direct MP3 links, 4 JUnit tests on SYNTHETIC JSON (archive.org unreachable from the sandbox; endpoints unverified)
- [x] Streamed magnets use the same player, Undo Jump, auto-rewind and DSP chain (no engine-specific audio code)
- [ ] Not verified: libtorrent on a real device (JNI load, `fetchMagnet`, piece deadlines, disk read after `havePiece` with mmap I/O), startup speed on poorly seeded torrents, battery. APK +about 15 MB.
- [ ] Deviations: no separate `LibraryRepository` class (kept in `BookRepository` + `DownloadWorker`); in-process data source instead of the localhost proxy first drafted. Search still needs a TorBox key before the Internet Archive source runs (existing gate); magnet rows work without it. Torrent streaming with no seeders stalls after 120 s per piece.

## Release result (PR #7 merged to main)
- [x] CI "Build APK" run #28 on merge commit aad482d: success. `assembleDebug` (NDK, CMake, libtorrent4j arm64) built on the GitHub runner in about 1m42s; APK upload and the GitHub release publish steps passed (tag should be `build-28`; release page not opened).
- [ ] Still not device-tested: magnet streaming/download (libtorrent JNI load, metadata fetch, piece reads) and the Internet Archive source against the live site.

## Phase 5 planning (docs only, no code)
- [x] Audited CLAUDE.md, SPEC.md, FEATURE_PROGRESS.md, app/build.gradle.kts; extended `.claude/rules/audio-dsp.md`; SPEC.md US-13..US-16; `VOTING_CARD.html` + `.claude/VOTING_CARD.md`
- [x] Already satisfied by Phases 3/4: float chain, HPF, de-esser, linear-phase FIR, limiter, native DFN3 isolator, Stop hook, deny rules, rules files. Not re-done.
- [ ] Waiting on vote (A / B). `./gradlew check` not run (docs-only). Not done: opusplan/Haiku model routing (not settable from here)

## Phase 5 (vote: Option A) - Kotlin compiles, lint + 55 JUnit tests pass; NOT device-tested; native build NOT run here (no CMake 3.22.1/NDK in this container)
- [x] `StudioVoiceChain`: pitch-tracked chest warmth (120-250 Hz, autocorrelation, eased), optional harmonic exciter (2nd/3rd, about -16 dB mix, default OFF), multi-band linear-phase FIR (250-800 -1.5, 800-1.8k +0.5, formant, 3.4-5k +1.5), Speaker profile (extra warmth, 100 Hz high-pass, 2:1 compressor)
- [x] `StudioAudioDSPChain`: Earbud mid/side widening (side x1.3, mono-safe), 30 ms linear crossfade against a latency-aligned dry path, soft limit; `PureVoiceState` switchboard + amber badge text
- [x] `audio/bluetooth/BluetoothAudioOptimizer`: Speaker/Earbud from connected output types (live via AudioDeviceCallback); Earbud AudioTrack min buffer 400 ms. It does NOT read or set the Bluetooth codec (no public API [UNCERTAIN])
- [x] Player: "Pure Voice: ON/OFF" pill + amber `[32-Bit Float | 48kHz]` badge (`ui/PureVoiceHud.kt`); Settings: "Harmonic exciter". Pill is disabled with a hint unless "Studio voice chain" is on (restart needed)
- [ ] Deviations: EQ is static, not level-dynamic; Pure Voice crossfades the Studio chain only (neural isolator keeps its own Settings switch); no 96 kHz; no NNAPI/Vulkan; latency 40-70 ms with the isolator; exciter/warmth/profile values untuned by ear
- [ ] Run `./gradlew assembleDebug` in CI (native part) and listen on a phone and on earbuds

## Phase 6 (brief, no vote) - unit tests + lintDebug pass here; native/CI build pending; NOT device-tested
- [x] `data/DbCipher.kt`: SQLCipher (`sqlcipher-android` 4.10.0: 4.20.0 needs compileSdk 36) + key in EncryptedSharedPreferences; plain -> encrypted migration via `sqlcipher_export`, row-count check, `.old` rename recovery; any error falls back to the plain DB
- [x] `diagnostics/`: `Diag` (Timber ring buffer, 2000 lines, off by default), `Redactor`, `DiagnosticExporter` zip (device, log, audio/isolator, stream, DB integrity); Settings: logging switch + "Export Diagnostic Package"
- [x] `torrent/StreamChapterParser`: M4B chapters from the partially downloaded file (in-process, no port), prefetches the missing `moov` pieces
- [x] `search/SearchGroups` + collapsible headers (Cyan / Amber / Emerald via `Hud` palette), instant toggle
- [x] `sync/AudiobookshelfWebSocketClient` (Socket.IO v4 listener, backoff) + manager: 10 s heartbeat, remote progress stored in Room
- [ ] Not verified: `sqlcipher_export` path on a phone (rawExecSQL with SELECT is recalled, not confirmed), ABS event shape, libtorrent partial reads, APK size (+SQLCipher native libs)
- [ ] Not done / declined: loopback proxy (conflicts with US-10), ABS remote pause/seek, Bluetooth codec status, model routing (opusplan/Haiku not settable here), Stop hook uses the repo's existing `./gradlew check --offline` form

## Phase 7 planning (Black & Gold UI; docs + mockup only, no code)
- [x] Audited CLAUDE.md, SPEC.md, FEATURE_PROGRESS.md, `.claude/settings.json`, `ui/` (Screens.kt, PureVoiceHud.kt), `res/` (indigo placeholder icon)
- [x] SPEC.md US-22..US-27 + defaults, `.claude/rules/ui-hud.md` Phase 7 section, `VOTING_CARD.html`, `.claude/VOTING_CARD.md`
- [ ] Waiting on vote: Option A (Black & Gold) / Option B (M3 dynamic). `./gradlew check` not run (docs-only). Not done: opusplan/Haiku routing.

## Phase 7 revision
- [x] New 4-style `VOTING_CARD.html` (no monospace). [ ] Waiting on vote 1-4 / mix. Docs only.

## Phase 7 build: 4 selectable themes (Kotlin compiles; NOT device-tested)
- [x] `ui/Theme.kt`: Editorial Library (default), Cinematic Cover, Quiet Matte, Vinyl & Brass as Material colour schemes, shapes and serif/sans titles; `Settings.uiTheme`; Settings screen chip row "Theme"; Settings screen now scrolls
- [x] Cinematic: blurred, darkened cover behind the app (blur works on Android 12+ only; older shows plain dark)
- [ ] Not done: bundled fonts (system Serif/SansSerif used), round record cover for Vinyl, bento Library layout, dual-timeline pill redesign, live spectrum, launcher icon, per-theme screen layouts. Colours/shapes only.

## Phase 7 build 2 (check passes; NOT device-tested)
- [x] Launcher icon: supplied black/gold art as adaptive icon (Grok watermark cropped out); old indigo icon removed
- [x] Vinyl theme: round player cover; Library: current/first book gets a larger 152 dp cover
- [ ] Still not done: bundled fonts, true bento library grid + All Books/Finished filters, live 5-band spectrum, dual-pill redesign, tablet two-pane layout, assembleDebug (native) not run here

## Phase 7 build 3: fonts + bento library (check passes; NOT device-tested)
- [x] Bundled variable fonts, SIL OFL 1.1, latin subset, converted from @fontsource-variable 5.3.0 (`res/font/*_var.ttf`, licences in `assets/licenses/`): Inter (body, all themes), Fraunces (Editorial titles), Outfit (Cinematic titles), Lora (Vinyl titles), Matte titles = Inter. About 340 KB total.
- [x] Library: filters All books / In progress / Downloaded / Finished; first book is a full-width hero card, the rest are cover tiles in an adaptive grid (160 dp min, so tablets and the Fold get more columns)
- [ ] Not done: live 5-band spectrum (needs a new audio processor), dedicated two-pane tablet layout, `assembleDebug` native build, in-app OFL licence screen

## Skip-silence loop (2026-12-26)
Root cause: Resample48k emitted a tail on every end-of-stream call, so Media3's drain never finished. Fixed; reproduced against Media3 1.5.1 pipeline sources in a throwaway harness. Not device-tested.
