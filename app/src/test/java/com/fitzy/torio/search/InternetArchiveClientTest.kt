package com.fitzy.torio.search

import org.junit.Assert.*
import org.junit.Test

/** SYNTHETIC JSON in the documented shape: archive.org is not reachable from the build sandbox. */
class InternetArchiveClientTest {
    @Test fun parsesSearchWithStringAndArrayFields() {
        val r = InternetArchiveClient.parseSearch("""{"response":{"docs":[
            {"identifier":"treasure_island_lv","title":"Treasure Island","creator":["Robert Louis Stevenson"]},
            {"identifier":"x2","title":["Second"],"creator":"Someone"},
            {"title":"no id"}]}}""")
        assertEquals(listOf("treasure_island_lv", "x2"), r.map { it.id })
        assertEquals("Robert Louis Stevenson", r[0].creator); assertEquals("Second", r[1].title)
    }

    @Test fun picksOneMp3RenditionInNaturalOrder() {
        val f = InternetArchiveClient.parseFiles("bk", """{"files":[
            {"name":"bk_10_64kb.mp3","format":"64Kbps MP3","size":"300"},
            {"name":"bk_02_64kb.mp3","format":"64Kbps MP3","size":"200"},
            {"name":"bk_01_64kb.mp3","format":"64Kbps MP3","size":"100"},
            {"name":"bk_01.ogg","format":"Ogg Vorbis","size":"90"},
            {"name":"bk_sample_64kb.mp3","format":"64Kbps MP3","size":"5"},
            {"name":"cover art.jpg","format":"JPEG","size":"9"}]}""")
        assertEquals(listOf("bk_01_64kb.mp3", "bk_02_64kb.mp3", "bk_10_64kb.mp3").map { "https://archive.org/download/bk/$it" }, f.urls)
        assertEquals(600L, f.sizeBytes); assertEquals(64, f.bitrate)
    }

    @Test fun fallsBackToVbrAndEncodesSpaces() {
        val f = InternetArchiveClient.parseFiles("bk", """{"files":[{"name":"Chapter 1.mp3","format":"VBR MP3","size":"1"}]}""")
        assertEquals(listOf("https://archive.org/download/bk/Chapter%201.mp3"), f.urls)
    }

    @Test fun noMp3GivesEmpty() = assertTrue(InternetArchiveClient.parseFiles("bk", """{"files":[]}""").urls.isEmpty())
}
