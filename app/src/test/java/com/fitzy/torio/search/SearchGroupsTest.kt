package com.fitzy.torio.search

import com.fitzy.torio.net.Provider
import com.fitzy.torio.net.SourceResult
import org.junit.Assert.*
import org.junit.Test

class SearchGroupsTest {
    private fun r(id: String, p: Provider, cached: Boolean = false) =
        SourceResult(id = id, provider = p, title = id, sizeBytes = 1, codec = "MP3", bitrateKbps = 64, seeders = 1, cached = cached)
    @Test fun groupsByProviderInBestFirstOrder() {
        val g = groupResults(listOf(r("a", Provider.TORBOX_SEARCH, true), r("b", Provider.AUDIOBOOKBAY), r("c", Provider.TORBOX_CLOUD), r("d", Provider.FULL_LENGTH), r("e", Provider.MAGNET)))
        assertEquals(listOf(ResultGroup.TORBOX_CACHE, ResultGroup.ABB, ResultGroup.FULL_LENGTH, ResultGroup.OTHER), g.map { it.first })
        assertEquals(listOf("a", "c"), g[0].second.map { it.id })
    }
    @Test fun uncachedTorrentIsOther() = assertEquals(ResultGroup.OTHER, groupOf(r("x", Provider.TORBOX_SEARCH, false)))
}
