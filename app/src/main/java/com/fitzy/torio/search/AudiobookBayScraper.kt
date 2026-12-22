package com.fitzy.torio.search

import com.fitzy.torio.net.Provider
import com.fitzy.torio.net.SourceParser
import com.fitzy.torio.net.SourceResult
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup

/** Jsoup scraper for an AudiobookBay mirror. Selectors follow the usual ABB theme; verify against the live site. */
class AudiobookBayScraper(private val http: OkHttpClient, private val base: () -> String) {
    /** Blocking: call from Dispatchers.IO. Opens at most [limit] post pages; results carry the torrent info hash. */
    fun search(query: String, limit: Int = 6): List<SourceResult> {
        val b = base().trimEnd('/')
        val links = Jsoup.parse(get("$b/?s=${java.net.URLEncoder.encode(query, "UTF-8")}"), b)
            .select("div.post .postTitle a[href], h2 a[href]").map { it.absUrl("href") to it.text().trim() }
            .filter { it.first.contains("/abss/") && it.second.isNotBlank() }.distinctBy { it.first }.take(limit)
        SearchLog.log { "AudiobookBay listing: ${links.size} post links" }
        return links.mapNotNull { (url, title) ->
            val text = runCatching { Jsoup.parse(get(url), url).text() }.getOrNull() ?: return@mapNotNull null
            val hash = Regex("""(?i)Info Hash:?\s*([0-9a-f]{40})""").find(text)?.groupValues?.get(1)?.lowercase() ?: return@mapNotNull null
            val size = SourceParser.parseSize(Regex("""(?i)File Size:?\s*([\d.,]+\s*[KMGT]B)""").find(text)?.groupValues?.get(1).orEmpty())
            val meta = "$title " + Regex("""(?i)Format:?\s*(\w+)""").find(text)?.groupValues?.get(1).orEmpty() + " " +
                Regex("""(?i)Bitrate:?\s*(\d+)\s*k""").find(text)?.groupValues?.get(1)?.let { "$it kbps" }.orEmpty()
            SourceResult("abb:$hash", Provider.AUDIOBOOKBAY, title, size, SourceParser.parseCodec(meta), SourceParser.parseBitrate(meta), 0, false, hash)
        }
    }

    private fun get(url: String): String = http.newCall(Request.Builder().url(url).header("User-Agent", "Mozilla/5.0").build()).execute().use {
        if (!it.isSuccessful) error("AudiobookBay HTTP ${it.code}")
        it.body?.string().orEmpty()
    }
}
