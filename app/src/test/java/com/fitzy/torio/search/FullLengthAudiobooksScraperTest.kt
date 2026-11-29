package com.fitzy.torio.search

import org.junit.Assert.*
import org.junit.Test

/** Fixtures are SYNTHETIC WordPress-style HTML, not captured from the real site (blocked in the build sandbox). */
class FullLengthAudiobooksScraperTest {
    private val list = """<html><body>
      <article class="post"><h2 class="entry-title"><a href="https://fulllengthaudiobooks.com/dune/">Dune - Frank Herbert</a></h2>
      <img src="https://x/dune.jpg"></article>
      <article class="post"><h2 class="entry-title"><a href="/messiah/">Dune Messiah</a></h2></article></body></html>"""
    private val post = """<html><body><h1 class="entry-title">Dune</h1><img class="wp-post-image" src="https://x/dune.jpg">
      <div class="entry-content"><p>Written by: Frank Herbert</p><p>Narrated by: Scott Brick</p>
      <audio><source src="https://cdn/dune-01.mp3"></audio><a href="https://cdn/dune-02.mp3">Part 2</a><a href="/about">About</a></div></body></html>"""

    @Test fun parsesSearchList() {
        val r = FullLengthAudiobooksScraper.parseList(list, "https://fulllengthaudiobooks.com")
        assertEquals(2, r.size)
        assertEquals("Dune - Frank Herbert", r[0].title)
        assertEquals("https://fulllengthaudiobooks.com/messiah/", r[1].url)
        assertEquals("https://x/dune.jpg", r[0].cover)
    }
    @Test fun parsesPostStreamsAndMeta() {
        val p = FullLengthAudiobooksScraper.parsePost(post, "https://fulllengthaudiobooks.com/dune/")
        assertEquals(listOf("https://cdn/dune-01.mp3", "https://cdn/dune-02.mp3"), p.streams)
        assertEquals("Frank Herbert", p.author)
        assertEquals("Scott Brick", p.narrator)
        assertEquals("https://x/dune.jpg", p.cover)
    }
    @Test fun layoutChangeGivesEmptyNotCrash() {
        assertTrue(FullLengthAudiobooksScraper.parseList("<html><body>nope</body></html>", "https://a").isEmpty())
        assertTrue(FullLengthAudiobooksScraper.parsePost("<html></html>", "https://a").streams.isEmpty())
    }
}
