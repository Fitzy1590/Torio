package com.fitzy.torio.search

import com.fitzy.torio.net.Provider
import com.fitzy.torio.net.SourceResult
import org.junit.Assert.*
import org.junit.Test

class SearchRankerTest {
    private fun r(title: String, codec: String = "MP3", kbps: Int = 64, seeders: Int = 0, cached: Boolean = false, hash: String? = null, size: Long = 0, url: String? = null) =
        SourceResult(hash ?: title, Provider.TORBOX_SEARCH, title, size, codec, kbps, seeders, cached, hash, url)

    @Test fun scoreStaysInRange() {
        val best = r("Dune Frank Herbert Unabridged", "M4B", 128, 50, true, "h1", 900L shl 20)
        assertTrue(SearchRanker.score(best, "Dune Frank Herbert") in 0..100)
        assertTrue(SearchRanker.score(r("zzz"), "Dune") in 0..100)
    }
    @Test fun cacheIsWorth35() {
        val q = "Dune"
        val d = SearchRanker.score(r("Dune", cached = true), q) - SearchRanker.score(r("Dune"), q)
        assertEquals(35, d)
    }
    @Test fun m4bBeatsMp3() {
        assertTrue(SearchRanker.score(r("Dune", "M4B"), "Dune") - SearchRanker.score(r("Dune", "MP3"), "Dune") >= 25)
    }
    @Test fun titleMismatchScoresLower() {
        assertTrue(SearchRanker.score(r("Dune Frank Herbert"), "Dune Frank Herbert") > SearchRanker.score(r("Cooking Basics"), "Dune Frank Herbert"))
    }
    @Test fun dedupeKeepsOnePerHashAndBestFirst() {
        val out = SearchRanker.rank(listOf(r("Dune", hash = "a"), r("Dune", cached = true, hash = "a"), r("Dune Messiah", "M4B", hash = "b")), "Dune")
        assertEquals(2, out.size)
        assertTrue(out[0].score >= out[1].score)
        assertTrue(out.first { it.best.hash == "a" }.best.cached)
    }
    @Test fun apostrophesDoNotSplitWords() {
        val q = "Assassin's Apprentice"
        assertEquals(SearchRanker.score(r("Assassin's Apprentice"), q), SearchRanker.score(r("Assassins Apprentice"), q))
    }
    @Test fun floorDropsUnrelatedTitlesOnly() {
        val out = SearchRanker.relevant(listOf(r("Robin Hobb - Assassins Apprentice"), r("Cooking Basics"), r("Dungeon.Crawler.Carl")), "Assassin's Apprentice")
        assertEquals(listOf("Robin Hobb - Assassins Apprentice"), out.map { it.title })
    }
    @Test fun nonLatinTitlesKeepTheirWords() {
        assertEquals(1, SearchRanker.relevant(listOf(r("Война и мир")), "война мир").size)
    }
    @Test fun duplicateReleasesGroupByNormalizedTitle() {
        val out = SearchRanker.rank(listOf(r("Dune (Unabridged) 64kbps", hash = "a"), r("Dune [MP3]", hash = "b"), r("Other Book", hash = "c")), "Dune")
        assertEquals(2, out.size)
        assertEquals(1, out.count { it.alternates.size == 1 })
    }
}
