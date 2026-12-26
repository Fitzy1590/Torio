# Torio product spec (current state and improvement goals)

How to read this file: Part 1 is the product spec and the review criteria for the UI/UX and search improvement work. The older phase-by-phase decision log (US-1 to US-27) is kept unchanged below as the "Appendix: decision log". Claims are grounded in code read on 2026-12-13 (`main` at e8511c1). Tags: [CODE] read in the source, [DOCS] stated in repo docs but not checked on a device, [INFERRED] reasoned from code, not observed running. Nothing in this repo has been device-tested, so no behaviour below is confirmed on a phone.

## 1. What Torio is
Native Android audiobook player (`com.fitzy.torio`, minSdk 26, target 35) that finds audiobooks from several sources, streams or downloads them (mainly through a TorBox account, also direct torrents and direct MP3/M4B links), and plays them with spoken-word audio processing. Progress is stored in Room every 3 s and can sync to Audiobookshelf. [CODE: CLAUDE.md, `Media3AudioService`, `sync/`]

## 2. Architecture (one paragraph per layer)
- `data/`: Room entities for books, tracks and progress (encrypted with SQLCipher, plain fallback), `Settings` (all keys and switches), `SyncRepository` with `LocalSyncRepository`. [CODE: `Db.kt`, `DbCipher.kt`]
- `net/`: `TorBoxApiClient` (cloud list, cache check, add, links), `IndexSearchClient` (Pirate Bay apibay cat 102 and Knaben), `SourceParser` (codec, bitrate, size, video filter), `SourceResult`, `BookRepository` (search orchestration, saving books, cover lookup via iTunes then Open Library), `Updater`. [CODE: `Net.kt`, `BookRepository.kt`]
- `search/`: `AudiobookBayScraper`, `FullLengthAudiobooksScraper`, `InternetArchiveClient` (LibriVox), `SearchRanker` (0-100 score), `SearchGroups` (UI grouping by provider). [CODE]
- `torrent/`: libtorrent4j sequential streaming through an in-process Media3 data source, plus chapter parsing from a partial M4B. [CODE]
- `player/` and `audio/`: Media3 service, chapters, Undo Jump, auto-rewind, sleep timer, Studio voice chain (float FIR EQ, de-esser), native DeepFilterNet3 isolator (JNI, off by default). [CODE]
- `ui/`: Compose screens in one 388-line `Screens.kt` (Search, Library, Player, Settings), `TorioViewModel`, `Theme.kt` with four selectable themes. Navigation has no animation by design. [CODE]
- Manual DI via `TorioApp.container`. Cross-device data only through `SyncRepository`. [CODE: CLAUDE.md]

## 3. Search today (how a query runs) [CODE: `BookRepository.search`]
1. A pasted `magnet:` link short-circuits to one "Your magnet (direct)" row.
2. Without a TorBox key the whole search stops with "Add your TorBox key in Settings", so the free sources (Full Length Audiobooks, LibriVox, AudiobookBay) are unreachable without a key.
3. Sources queried: TorBox cloud (torrent + usenet list filtered by text), apibay and Knaben (for the raw query and for "<query> Unabridged"; a third variant only when the query is an ISBN or ASIN), AudiobookBay scrape (up to 6 post pages), Full Length Audiobooks scrape (up to 5 post pages), Internet Archive LibriVox (up to 5 metadata calls).
4. Only the index queries run in parallel (a 3-thread pool). The scrapers, cache check and Internet Archive then run one after another on one thread. Nothing is shown until everything has finished. [INFERRED from the sequential code: slow with several providers]
5. Results are filtered to audiobooks, deduped by info hash, scored by `SearchRanker`, and shown grouped by provider in collapsible groups.

## 3b. Evidence from Luke's diagnostic export and screenshots (2026-12-13)
Source: `torio-diagnostics-20261213-212443.zip` and two screenshots (Player, Settings). Device: Samsung SM-F956B (foldable, arm64-v8a, 11 GB RAM).
- E0. Luke (2026-12-13): searches return wrong but similar results, and adding TorBox results to the library often fails. Luke says it fails on CACHED (Instant) results, so the uncached-timeout cause (P11) is not the main explanation. Matches P1, P2, P6 (ranking) and P11 to P15 (add flow) below. Which error text appears on a failed add is not yet known.
- E1. `log.txt` is "log is on but empty". Logging was ON, so the export holds no search queries, provider counts, errors or timings. Search code has no Timber calls (the Phase 6 note says one-line Timber calls exist only where added). Consequence: the real cause of poor results cannot be read from this export. Every search-quality claim in section 4 is therefore still code-derived, not observed. [CODE + export]
- E2. Settings show a TorBox key is set, so the "no key blocks search" problem (P3) does not hit Luke's device; it only affects fresh installs. AudiobookBay address is `https://audiobookbay.lu`. [screenshot]
- E3. Library holds "Robin Hobb-Assassin's Apprentice" with cover, 28 chapters, played from 0:00:49, so at least one source path (title shape `Author-Title`, track file `001-AssassinsApprentice`) works end to end. The title is a raw release name and the Player subtitle is a raw file name. [screenshot]
- E4. Player shows a 0:45:38 total beside a "Whole book" switch that is on, "1% of book listened", and a scrubber dot at the far right at 0:00:49. This looks like the whole-book scrubber showing a per-track length; unconfirmed. [INFERRED from screenshot]
- E5. Studio chain, exciter and neural isolation are ON in Settings, but the export says "Float pipeline badge: not active" and "Isolator: not running"; the Player says "Starts with the next track". The Phase 5/3 notes say these need an app restart. [export + screenshot]
- E6. The "Pure Voice: ON" pill and its hint use a monospace font, which the Phase 7 revision said to avoid. [screenshot; U1 not visible here]
- E7. The torrent engine shows `session=false, active=0`; the DB is `PLAIN` (integrity ok), so the SQLCipher migration did not leave an encrypted DB on this device. [export]
- Named test queries (Luke, 2026-12-13): (1) `Dungeon Crawler Carl`, expected book = Dungeon Crawler Carl (Matt Dinniman, book 1); (2) `Assassin's Apprentice by Robin Hobb`, expected book = Assassin's Apprentice (Farseer Trilogy book 1; the library copy is read by Paul Boehmer). Luke says both give poor results; what exactly is wrong (nothing found, wrong books, wrong edition) is not stated. Query 2 also exercises the "title by author" form (AC-S3). These are fixture queries 1 and 2 for AC-S1.

## 4. Known problems (why results feel poor)
Each item names the evidence. Items marked [INFERRED] are likely causes, not measured.
- P1. No relevance floor. The ranker gives title-word overlap at most 14 of 100 points, so a cached, high-bitrate, wrong book can outrank an uncached correct one, and nothing is dropped for being irrelevant. [CODE: `SearchRanker.score`]
- P2. Query handling is naive. The raw string goes to every source. There is no author/title split, no normalisation (case, punctuation, "the", series numbers such as "Book 2"), no typo tolerance, and the spec'd "Title Author" query does not exist (the queries are `q`, `q Unabridged`, and an ID query). Knaben always gets " audiobook" appended and is not limited to the audio category. [CODE]
- P3. Key wall. Free sources are hidden behind the TorBox key check. [CODE]
- P4. Slow and all-or-nothing. Sequential scraping and no incremental results; a slow or blocked mirror delays everything. The progress log says network timeouts are 15 s / 45 s, so one dead mirror can add up to that per request. [DOCS/INFERRED]
- P5. Source parsing is fragile. The AudiobookBay and Full Length Audiobooks CSS selectors and the apibay/Knaben/checkcached response shapes were written from memory and never run against the live sites (the docs say so repeatedly). Any failure shows up as an error line, so real recall is unknown. [DOCS + CODE]
- P6. Weak duplicate handling. Grouping uses exact equality of a normalised title, so "Dune - Frank Herbert (Unabridged)" and "Frank Herbert - Dune" stay separate. The ranker returns best + alternates, but `BookRepository.search` flattens them back into one list, so the "one collapsible header per book" behaviour in `.claude/rules/search-ranker.md` is not reached. [CODE]
- P7. Ranking signals are proxies. "M4B with chapters" is scored as codec == M4B; duration match uses size/bitrate; `cached` is only set for hashes that passed through the TorBox cache check (not for Full Length Audiobooks or Internet Archive). `SourceResult.quality` exists but is unused by the ranker. [CODE]
- P8. Results are bare text rows. No cover, author, narrator, length or score appears in a result row, although US-25 promised a score badge and provider filter badges. Covers are only fetched after a book is saved. [CODE: `SourceCard`, `lookupCover`]
- P9. Internet Archive covers only the LibriVox collection, and its Lucene query puts the raw text in `title:(...) OR creator:(...)`, which may match any word rather than the phrase. [CODE/INFERRED]
- P11. Cached-add path, candidate causes. Luke reports the failure on cached results, so the list below is ordered for that case. None is confirmed; each says what would confirm it. Path read: `checkcached` marks the hash, then `ensureInAccount` calls `createtorrent` and polls `mylist` (10 x 1.5 s) until the file list is non-empty, then `saveSource` keeps files with extensions m4b, mp3, m4a, aac, flac, ogg, opus, wav. [CODE: `Net.kt`, `BookRepository.saveSource`]
  - P11a. "Instant" may be wrong. `cachedHashes` accepts three response shapes and, for the object shape, treats every key as cached. If TorBox lists non-cached hashes with a false/null value, they would all show as Instant and then behave as uncached (15 s timeout, "still preparing"). Hash-only cache check also says nothing about the files inside. [CODE; UNCERTAIN, only a captured `checkcached` response confirms]
  - P11b. TorBox failure hidden behind a generic message. `call()` checks only the HTTP status. A 200 reply with `success:false` (plan restriction, active or hourly create limit, rate limit) leaves no torrent id, and the code then polls and reports "still preparing". A 4xx/429 shows only the first 120 characters. Possible: a limit on creating torrents per hour that bulk-adding hits. [CODE; the API behaviour is UNCERTAIN, the add log (AC-S0) shows the real `success`/`detail`]
  - P11c. The new torrent is found by scanning the whole `mylist` by hash on every poll. `createtorrent` returns the new id, but `ensureInAccount` polls without using `mylist?id=`; if TorBox pages or caps the full list, or the hash differs in form (case, base32), the new item is not found. [CODE; UNCERTAIN whether the list is capped]
  - P11d. Files empty or in a different state right after add. A cached torrent may appear in `mylist` with an empty or partial `files` list for a moment, or with a state other than ready; the code treats only "non-empty files" as success and ignores the state field. [CODE; UNCERTAIN, needs a captured `mylist` response]
  - P11e. Wrong files for the book. Only file extensions are checked. A cached torrent that is a multi-book bundle, has a bonus/sample folder, or has files named differently from the title is accepted whole, and an archive-only or unusual-extension torrent fails with "No audio files found in this source (...)". [CODE]
  - P11f. Sent magnet has no trackers (hash + title only). For cached torrents this should not matter. [CODE; low likelihood]
  - P11g. Account limits, for example a free plan that cannot add torrents, would give a 403 text from TorBox. [UNCERTAIN, no evidence]
- P12. Failed adds are invisible and leave debris: the error shows as one red line at the top of the Search list and is replaced by the next action; nothing is logged; a half-added torrent stays in the TorBox cloud and later shows as a "TorBox Cloud" result. For uncached results the 15 s wait (about 10 polls) will fail by design. [CODE + DOCS]
- P10. Silent narrowing: results under 5 MB are dropped, results with unknown size pass, and results are never re-queried or paged. [CODE]

## 5. Known problems (UI/UX) [CODE: `Screens.kt`, `ui/rules`]
- U1. Search rows use emoji status dots and bracketed group labels (`[AudioBookBay - Magnet] (3)`), which sits against the Phase 7 revision in the log below ("badges become dots + plain text") and Luke's no-emoji-buttons preference. [CODE + DOCS]
- U2. Three equal-weight buttons (Stream Live, Download, Add to library) on every row; no single primary action and no detail view.
- U3. Only one text field and a spinner on the Search tab: no recent searches, suggestions, filters (format, source, cached only) or sort control, and no empty-state guidance beyond "No results".
- U4. All screens live in one `Screens.kt`; the Phase 7 plan to split it and add the two-pane tablet layout, live spectrum and dual-timeline redesign is not done. [DOCS]
- U5. Settings is one long scrolling screen mixing keys, DSP, sync, diagnostics and themes. [INFERRED from `SettingsScreen` and the Phase 7 notes]
- U6. Library has filters (All, In progress, Downloaded, Finished) and a hero card, but no text search or sort control in the library. [DOCS + INFERRED]

## 6. Goals
G1. Search returns the book the user typed in the top 3 rows for typical queries, with the best playable source first.
G2. Results appear progressively, and the free sources work without a TorBox key.
G3. A result row tells the user what the book is (cover, title, author, narrator, length) and why it ranks where it does (cached, M4B, bitrate, seeds).
G4. The UI feels like one designed product across Search, Library, Player and Settings, usable one-handed, with 44 dp touch targets and no unexplained jargon.
G5. Nothing regresses: playback, progress saving, sync and DSP behave as today.

## 7. Acceptance criteria (checkable; thresholds are proposals Luke can edit)
Search quality
- AC-S0. Search and add flows log through Timber when logging is on. Add attempts: result id/provider, cached flag, each TorBox call (endpoint name, HTTP status, raw TorBox response body for `checkcached`, `createtorrent` and `mylist` (hashes and tokens redacted, truncated to 2 KB), TorBox `success`/`error`/`detail` fields, elapsed ms), poll count, final outcome and the exact error shown to the user. For each search, the query and each variant sent, per provider the result count, latency in ms and error text, and the top 10 final rows with score. Keys, tokens and hashes stay redacted by the existing `Redactor`. A unit test checks the log lines and the redaction. Luke re-exports a diagnostic package after one real search to supply real data for AC-S1 and AC-S7.
- AC-S1. A fixture file `app/src/test/resources/search_queries.json` holds at least 25 queries (title only, title + author, misspelt, series entries, ISBN, ASIN) with the expected book per query and recorded, saved provider responses. A JVM test replays them with no network. For at least 85 percent of queries the expected book is in the top 3 rows, and for at least 95 percent it is in the top 10. The test fails below those numbers.
- AC-S2. `SearchRanker` has a relevance floor: a result whose title shares fewer than half of the query's meaningful words (after normalisation) is dropped or ranked below every matching result, covered by unit tests, including the "cached wrong book vs uncached right book" case.
- AC-S3. A query parser splits "title by author" and "author - title" forms and normalises case, punctuation, leading "the", and edition words. Unit tests cover at least 10 inputs.
- AC-S4. Near-duplicate releases (author/title order swapped, edition words, bracket text) collapse under one header whose child count is shown; test with at least 5 title pairs.
- AC-S5. With no TorBox key, searching still queries Full Length Audiobooks, Internet Archive and AudiobookBay, and the TorBox-only rows show a "needs TorBox key" hint instead of blocking search. Unit test on `BookRepository.search` with a fake client.
- AC-S6. Providers run concurrently with a per-provider timeout of at most 10 s. The first results are emitted as soon as one provider returns; one failing provider does not remove the others (existing behaviour, keep a test). A fake-clock test shows total latency is about the slowest provider, not the sum.
- AC-S9. Add to library is honest and resilient: TorBox `success=false` or an error `detail` is surfaced verbatim (not as "still preparing"); an uncached torrent is queued and the UI says "TorBox is downloading this, X% done, it will appear in Library when ready" (a pending library state with a retry or background check) instead of failing after 15 s; the original magnet with trackers is sent when known. Unit tests with a fake TorBox server cover: `checkcached` in list, object and false-valued shapes (only truly cached hashes become Instant), cached success using the id from `createtorrent`, uncached then ready, `success=false`, HTTP 4xx/429, empty file list, archive-only torrent.
- AC-S10. A failed add shows a persistent error on the row it belongs to (not one shared line at the top), and does not leave an unlabelled half-added torrent without telling the user.
- AC-S7. Scraper and index parsers each have a saved real response fixture (HTML/JSON captured from the live site by Luke or a device with network) in `app/src/test/resources/`, not synthetic data, and the parsers pass on them.
- AC-S8. Each result row can show author, narrator (when the source has it), estimated length, and the 0-100 score with a one-line reason such as "Cached, M4B, 96 kbps". Unit test the reason string.

UI/UX
- AC-U1. No emoji in the UI and no hex literals outside `Theme.kt` (grep-checkable).
- AC-U2. Every tappable element is at least 44 dp (Compose test or lint-style check on the Search, Library and Player screens).
- AC-U3. Search rows have one primary action (Play) with Download and Add to library in an overflow or detail sheet.
- AC-U4. Search has an idle state (recent searches), an empty state with a reason and a next step, an error state per provider, and filter chips for format and "Instant only".
- AC-U5. `Screens.kt` is split by screen with no behaviour change; `./gradlew assembleDebug` and `./gradlew check --offline` pass before and after.
- AC-U6. Width of at least 600 dp uses a two-pane layout (list + detail) on Library and Search (Compose preview or screenshot test).

Non-regression
- AC-R1. `./gradlew check --offline` and `./gradlew assembleDebug` pass; existing 55+ JUnit tests still pass.
- AC-R2. No change to `ProgressDao` write cadence (3 s), `SyncRepository` routing, API key handling, `.github/workflows/**`, or any env/secret file.
- AC-R3. Every new provider or parser fix ships with a failing-first test (rule from `.claude/rules/search-ranker.md`).

## 8. Out of scope for this effort
Audio DSP tuning, Audiobookshelf sync behaviour, the native isolator, the updater, CI changes. They are listed in the log below and stay as they are unless asked.

## 9. Open questions for Luke
1. (Partly answered.) Which exact searches give bad results today (a few titles + the book you expected)? Answered with two titles (see the named test queries in section 3b); still open: what was wrong in each (no results, wrong books, wrong edition).
2. Answered: Luke says a TorBox key is always set (E2). AC-S5 stays for fresh installs; say if you want it dropped.
3. Theme is Vinyl & Brass (Luke confirmed). Keep all four themes, or make Vinyl & Brass the default and drop the rest?
3b. What exact error text appears when adding a TorBox result fails (for example "still preparing", "No audio files found", or a TorBox error)? Does it happen on rows marked Instant, on uncached rows, or both?
4. The export had an empty log (E1). After the AC-S0 logging ships, one search plus a new export gives real provider data; a saved AudiobookBay or Full Length Audiobooks result page would also work now.

---

# Appendix: decision log (Phases 1-7, unchanged)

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

## Robustness criteria (2026-12-24 audit)
- AC-R1: deleting a book unloads it from the player, stops its download and asks for confirmation first.
- AC-R2: if the database key is unavailable, the encrypted file is left untouched.
- AC-R3: a malformed audio file never crashes chapter parsing.
- AC-R4: a failed Audiobookshelf push does not block other books and is replayed later.
- AC-R5: when two books are opened in quick succession, the later one plays.
- Given audio that is resampled to 48 kHz, When Skip silence or speed changes mid-play, Then playback continues without stalling (processors emit their end-of-stream tail once).
