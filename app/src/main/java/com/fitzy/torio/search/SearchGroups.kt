package com.fitzy.torio.search

import com.fitzy.torio.net.Provider
import com.fitzy.torio.net.SourceResult

enum class ResultGroup(val label: String) {
    ABB("AudioBookBay - Magnet"), FULL_LENGTH("Full Length Audiobooks"), TORBOX_CACHE("TorBox Instant Cache"), OTHER("Other sources")
}

fun groupOf(r: SourceResult): ResultGroup = when {
    r.provider == Provider.AUDIOBOOKBAY -> ResultGroup.ABB
    r.provider == Provider.FULL_LENGTH -> ResultGroup.FULL_LENGTH
    r.provider == Provider.TORBOX_CLOUD || (r.provider == Provider.TORBOX_SEARCH && r.cached) -> ResultGroup.TORBOX_CACHE
    else -> ResultGroup.OTHER
}

/** Groups in order of their best-ranked result; rows keep the ranker's order inside each group. */
fun groupResults(results: List<SourceResult>): List<Pair<ResultGroup, List<SourceResult>>> =
    results.groupBy(::groupOf).entries.map { it.key to it.value }
