package com.fitzy.torio.search

import com.fitzy.torio.net.Provider
import com.fitzy.torio.net.SourceResult
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class SearchLogTest {
    private val lines = mutableListOf<String>()
    private val hash = "0123456789abcdef0123456789abcdef01234567"

    @After fun off() { SearchLog.sink = null }

    @Test fun nothingIsBuiltWhileOff() {
        SearchLog.log { error("must not run") }
    }
    @Test fun timedRecordsCountAndError() {
        SearchLog.sink = { lines += it }
        SearchLog.timed("Knaben", List<Int>::size) { listOf(1, 2) }
        runCatching { SearchLog.timed("Knaben", List<Int>::size) { error("HTTP 500") } }
        assertTrue(lines[0].startsWith("Knaben: 2 results in "))
        assertTrue(lines[1].contains("HTTP 500"))
    }
    @Test fun bodyRedactsHashesAndAccountIdThenCuts() {
        val out = SearchLog.body("""{"auth_id":"abc-123","hash":"$hash"}""")
        assertFalse(out.contains(hash)); assertFalse(out.contains("abc-123"))
        assertEquals(2048, SearchLog.body("x".repeat(5000)).length)
        assertFalse(SearchLog.body("y".repeat(2030) + " " + hash).contains("0123456789"))
    }
    @Test fun rowShowsScoreAndTitle() {
        val row = SearchLog.row(SourceResult("a", Provider.ARCHIVE, "Dune", 5L shl 20, "MP3", 64, 0, false), 42)
        assertTrue(row.startsWith("score=42 ARCHIVE") && row.endsWith("| Dune"))
    }
}
