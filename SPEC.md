# SPEC: Torio (com.fitzy.torio)
Android audiobook player: TorBox/AIOStreams search, stream/download, DSP voice clarity, Room-backed progress/library, SyncRepository hook for Phase 2 Windows sync.

## Vote
- [x] Option A: Full Native Torio Engine (v0.1-0.3)
- [ ] Option B: Basic Audio Player Wrapper

## Phase 2 vote (awaiting user, see VOTING_CARD.html)
- [ ] Option A: Incremental Spec-Kit upgrade (chapters, spoken-word DSP, Undo Jump, Audiobookshelf sync)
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
- ABS sync transport: REST session sync (documented) vs WebSocket heartbeat (requested). Needs your call.
- "Encrypted Room" needs SQLCipher (new dependency, APK size +~7 MB). Needs your call.
- New code uses packages `audio/` and `sync/` as requested; existing code lives in `player/`.
