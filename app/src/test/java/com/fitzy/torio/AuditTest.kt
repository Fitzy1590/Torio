package com.fitzy.torio

import com.fitzy.torio.search.FullLengthAudiobooksScraper
import com.fitzy.torio.search.InternetArchiveClient
import com.fitzy.torio.sync.answerWithin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuditTest {
    @Test fun archiveQueryKeepsOnlyWords() {
        assertEquals("Dune Messiah and title", InternetArchiveClient.plainWords("Dune (Messiah AND title:"))
        assertEquals("Assassin's Apprentice", InternetArchiveClient.plainWords("\"Assassin's\" Apprentice"))
        assertEquals("", InternetArchiveClient.plainWords("()"))
    }

    @Test fun scrapedStreamsMustBeWebLinks() {
        val p = FullLengthAudiobooksScraper.parsePost(
            """<a href="file:///data/x.mp3">a</a><a href="https://e.org/1.mp3">b</a>""", "https://e.org/post")
        assertEquals(listOf("https://e.org/1.mp3"), p.streams)
    }

    @Test fun slowBlockingCallDoesNotStallTheCaller() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val start = System.currentTimeMillis()
        assertNull(scope.answerWithin(100) { Thread.sleep(2_000); 1 })
        assertTrue(System.currentTimeMillis() - start < 1_500)
        assertEquals(2, scope.answerWithin(1_000) { 2 })
    }
}
