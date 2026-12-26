package com.fitzy.torio.search

import com.fitzy.torio.net.Provider
import com.fitzy.torio.net.SourceResult
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup

data class FlaListing(val title: String, val url: String, val cover: String?)
data class FlaPost(val author: String, val narrator: String, val cover: String?, val streams: List<String>)

/** Jsoup scraper for fulllengthaudiobooks.com. CSS selectors are guesses (generic WordPress); verify against the live site. */
class FullLengthAudiobooksScraper(private val http: OkHttpClient) {
    /** Blocking: call from Dispatchers.IO. Opens at most [limit] post pages. */
    fun search(query: String, limit: Int = 5): List<SourceResult> {
        val list = parseList(get("$BASE/?s=${java.net.URLEncoder.encode(query, "UTF-8")}"), BASE).take(limit)
        SearchLog.log { "Full Length Audiobooks listing: ${list.size} posts" }
        return list.mapNotNull { l ->
            val p = runCatching { parsePost(get(l.url), l.url) }.getOrNull() ?: return@mapNotNull null
            if (p.streams.isEmpty()) return@mapNotNull null
            val codec = if (p.streams.first().substringBefore('?').endsWith(".m4b", true)) "M4B" else "MP3"
            val label = listOf(l.title, p.narrator.takeIf { it.isNotBlank() }?.let { "read by $it" }).filterNotNull().joinToString(" · ")
            SourceResult("fla:${l.url}", Provider.FULL_LENGTH, label, 0L, codec, 0, 0, false, directUrl = p.streams.first(), parts = p.streams)
        }
    }

    private fun get(url: String): String = http.newCall(Request.Builder().url(url).header("User-Agent", "Mozilla/5.0").build()).execute().use {
        if (!it.isSuccessful) error("Full Length Audiobooks HTTP ${it.code}")
        it.body?.string().orEmpty()
    }

    companion object {
        const val BASE = "https://fulllengthaudiobooks.com"
        private val audioExt = Regex("""\.(mp3|m4b|m4a)(\?.*)?$""", RegexOption.IGNORE_CASE)

        fun parseList(html: String, base: String): List<FlaListing> {
            val d = Jsoup.parse(html, base)
            return d.select("article h2 a[href], h2.entry-title a[href]").distinctBy { it.absUrl("href") }.map { a ->
                val art = a.closest("article")
                FlaListing(a.text().trim(), a.absUrl("href"), art?.selectFirst("img[src]")?.absUrl("src")?.takeIf { it.isNotBlank() })
            }.filter { it.title.isNotBlank() && it.url.isNotBlank() }
        }

        fun parsePost(html: String, url: String): FlaPost {
            val d = Jsoup.parse(html, url)
            val streams = (d.select("audio[src], audio source[src]").map { it.absUrl("src") } +
                d.select("a[href]").map { it.absUrl("href") }.filter { audioExt.containsMatchIn(it) }).filter { it.startsWith("http://") || it.startsWith("https://") }.distinct()
            val text = d.text()
            fun field(vararg keys: String) = keys.firstNotNullOfOrNull { k ->
                Regex("""(?i)$k\s*(?:by)?\s*:?\s*([A-Z][\w.'’-]*(?: [A-Z][\w.'’-]*){0,3})""").find(text)?.groupValues?.get(1)
            }?.replace(Regex("""\s+(Narrated|Written|Read|Part|Author|Narrator)\b.*$"""), "").orEmpty()
            return FlaPost(field("Written by", "Author"), field("Narrated by", "Narrator", "Read by"),
                d.selectFirst("img.wp-post-image[src], .entry-content img[src]")?.absUrl("src")?.takeIf { it.isNotBlank() }, streams)
        }
    }
}
