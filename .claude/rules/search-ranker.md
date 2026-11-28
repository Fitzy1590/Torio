---
paths:
  - "app/src/main/java/com/fitzy/torio/search/**"
  - "app/src/main/java/com/fitzy/torio/net/BookRepository.kt"
  - "app/src/main/java/com/fitzy/torio/net/Net.kt"
---
# Search + ranker rules
- Ranker is a pure Kotlin function `SearchRanker.score(SourceResult, Query): Int` (0-100), JVM unit-tested. No Android types.
- Weights (sum 100): TorBox instant cache 35, single-file M4B with chapters 25, metadata + duration match 20, bitrate 10, seeders / direct stream 10. Each term is clamped to its cap.
- Tie-break: higher score, then cached, then seeders. Identical info-hash -> keep one row (merge sources).
- Duplicate releases of one book group under one collapsible header in the UI; the header shows the best child score.
- TorBox: 3 parallel queries (`Title Author`, `Title Unabridged`, `ASIN/ISBN` when known); one batched `checkcached` call per merged hash list (chunked, as `Net.kt` does now). A failed query reports its own error; it never blanks the others.
- Scraper (`FullLengthAudiobooksScraper`): Jsoup on `Dispatchers.IO`, 15 s timeout, CSS selectors isolated in one object and covered by a saved-HTML fixture test. Never block the UI thread; a layout change returns an error row, not a crash.
- Source badges: `TorBox - Instant Stream`, `Full Length Audiobooks`, `TorBox - Torrent Download`. Colours come from theme tokens.
- API keys stay in `Settings`; never log request URLs that contain them.
- Every ranker or parser bug fix starts with a failing test in `app/src/test/`.
