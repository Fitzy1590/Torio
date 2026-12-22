package com.fitzy.torio.search

import com.fitzy.torio.net.SourceResult

/** A ranked release plus other releases of the same book (shown under one collapsible header). */
data class RankedResult(val best: SourceResult, val score: Int, val alternates: List<SourceResult> = emptyList())

/** Pure 0-100 scorer: cache 35, M4B 25, metadata 20, bitrate 10, seeders/direct 10. */
object SearchRanker {
    private val noise = Regex("""(?i)\b(unabridged|abridged|audiobook|chapterized|chaptered|m4b|mp3|flac|aac|\d+\s?kbps|full|length)\b""")

    /** Drops titles that share no word with the query. A query with no usable words keeps everything. */
    fun relevant(results: List<SourceResult>, query: String): List<SourceResult> {
        val q = tokens(query)
        if (q.isEmpty()) return results
        return results.filter { r -> val t = norm(r.title).replace(" ", ""); q.any { it in t } }
    }

    fun score(r: SourceResult, query: String): Int {
        val cache = if (r.cached) 35 else 0
        // Single-file M4B is the proxy for "one file with chapters": SourceResult has no file count. [PLAUSIBLE]
        val m4b = if (r.codec == "M4B") 25 else 0
        val q = tokens(query)
        val t = tokens(r.title)
        val overlap = if (q.isEmpty()) 0.0 else q.count { it in t }.toDouble() / q.size
        // Duration precision: estimated hours from size/bitrate; audiobooks are roughly 1-100 h. 6 of the 20 pts.
        val hours = if (r.sizeBytes > 0 && r.bitrateKbps > 0) r.sizeBytes * 8.0 / (r.bitrateKbps * 1000.0) / 3600.0 else -1.0
        val dur = if (hours in 1.0..100.0) 6 else 0
        val meta = (overlap * 14).toInt() + dur
        val bitrate = when { r.codec == "FLAC" -> 10; r.bitrateKbps >= 128 -> 10; r.bitrateKbps >= 96 -> 7; r.bitrateKbps >= 64 -> 5; r.bitrateKbps > 0 -> 2; else -> 0 }
        val health = if (r.directUrl != null) 10 else when { r.seeders >= 20 -> 10; r.seeders >= 5 -> 6; r.seeders >= 1 -> 3; else -> 0 }
        return (cache + m4b + meta + bitrate + health).coerceIn(0, 100)
    }

    /** Dedupes by hash (keeping the cached copy), scores, groups near-identical titles, best first. */
    fun rank(results: List<SourceResult>, query: String): List<RankedResult> {
        val byHash = results.groupBy { it.hash ?: it.id }.values.map { g -> g.firstOrNull { it.cached } ?: g.first() }
        val scored = byHash.map { it to score(it, query) }.sortedWith(compareByDescending<Pair<SourceResult, Int>> { it.second }.thenByDescending { it.first.cached }.thenByDescending { it.first.seeders })
        return scored.groupBy { norm(it.first.title) }.values.map { g -> RankedResult(g[0].first, g[0].second, g.drop(1).map { it.first }) }
            .sortedByDescending { it.score }
    }

    private fun tokens(s: String) = norm(s).split(' ').filter { it.length > 1 }.toSet()
    private fun norm(s: String) = s.replace(Regex("""[\[(].*?[\])]"""), " ").replace(noise, " ").lowercase().replace(Regex("""['\u2019]"""), "").replace(Regex("""[^\p{L}\p{Nd} ]"""), " ").replace(Regex("""\s+"""), " ").trim()
}
