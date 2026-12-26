package com.fitzy.torio.search

import com.fitzy.torio.net.Provider
import com.fitzy.torio.net.SourceResult
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder

data class IaItem(val id: String, val title: String, val creator: String)
data class IaFiles(val urls: List<String>, val sizeBytes: Long, val bitrate: Int)

/** Public-domain / open-licence audiobooks from the Internet Archive's LibriVox collection (direct MP3 links). Endpoints unverified live. */
class InternetArchiveClient(private val http: OkHttpClient) {
    /** Blocking: call from Dispatchers.IO. Reads the file list of at most [limit] items. */
    fun search(query: String, limit: Int = 5): List<SourceResult> {
        val words = plainWords(query)
        if (words.isEmpty()) return emptyList()
        val q = "(title:($words) OR creator:($words)) AND collection:(librivoxaudio) AND mediatype:(audio)"
        val url = "$BASE/advancedsearch.php?q=${enc(q)}&fl[]=identifier&fl[]=title&fl[]=creator&rows=$limit&output=json"
        return parseSearch(get(url)).take(limit).mapNotNull { item ->
            val f = runCatching { parseFiles(item.id, get("$BASE/metadata/${item.id}")) }.getOrNull() ?: return@mapNotNull null
            if (f.urls.isEmpty()) return@mapNotNull null
            val label = listOfNotNull(item.title, item.creator.takeIf { it.isNotBlank() }?.let { "by $it" }, "LibriVox").joinToString(" · ")
            SourceResult("ia:${item.id}", Provider.ARCHIVE, label, f.sizeBytes, "MP3", f.bitrate, 0, false, directUrl = f.urls.first(), parts = f.urls)
        }
    }

    private fun get(url: String): String = http.newCall(Request.Builder().url(url).build()).execute().use {
        if (!it.isSuccessful) error("Internet Archive HTTP ${it.code}")
        it.body?.string().orEmpty()
    }

    companion object {
        const val BASE = "https://archive.org"
        /** The query goes into Lucene syntax: keep words only, so brackets, quotes and colons cannot break or rewrite it. */
        fun plainWords(query: String) = query.replace(Regex("""[^\p{L}\p{Nd}' ]"""), " ").split(' ')
            .filter { it.isNotBlank() }.joinToString(" ") { if (it in setOf("AND", "OR", "NOT")) it.lowercase() else it }

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

        fun parseSearch(json: String): List<IaItem> =
            Json.parseToJsonElement(json).jsonObject["response"]?.jsonObject?.get("docs")?.jsonArray.orEmpty().mapNotNull { e ->
                val o = e.jsonObject
                val id = o["identifier"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                IaItem(id, first(o["title"]) ?: id, first(o["creator"]).orEmpty())
            }

        /** Title/creator may be a string or an array of strings. */
        private fun first(e: JsonElement?): String? = when (e) {
            is JsonArray -> e.firstOrNull()?.jsonPrimitive?.contentOrNull
            is JsonPrimitive -> e.contentOrNull
            else -> null
        }?.trim()?.takeIf { it.isNotEmpty() }

        /** Picks one MP3 rendition (64 kbps, else VBR) so chapters are not duplicated, in natural file order. */
        fun parseFiles(id: String, json: String): IaFiles {
            val files = Json.parseToJsonElement(json).jsonObject["files"]?.jsonArray.orEmpty().map { it.jsonObject }
            fun fmt(o: JsonObject) = o["format"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val wanted = listOf("64Kbps MP3", "VBR MP3", "128Kbps MP3").firstOrNull { w -> files.any { fmt(it) == w } } ?: return IaFiles(emptyList(), 0, 0)
            val picked = files.filter { fmt(it) == wanted && it["name"]?.jsonPrimitive?.contentOrNull?.contains("_sample", true) == false }
                .mapNotNull { o -> o["name"]?.jsonPrimitive?.contentOrNull?.let { it to (o["size"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L) } }
                .sortedWith { a, b -> natural(a.first, b.first) }
            val urls = picked.map { "$BASE/download/$id/${URLEncoder.encode(it.first, "UTF-8").replace("+", "%20")}" }
            return IaFiles(urls, picked.sumOf { it.second }, Regex("""\d+""").find(wanted)?.value?.toIntOrNull() ?: 0)
        }

        private fun natural(a: String, b: String): Int {
            val ra = Regex("""\d+|\D+""").findAll(a).map { it.value }.toList(); val rb = Regex("""\d+|\D+""").findAll(b).map { it.value }.toList()
            for (i in 0 until minOf(ra.size, rb.size)) {
                val x = ra[i]; val y = rb[i]
                val c = if (x[0].isDigit() && y[0].isDigit()) x.toBigInteger().compareTo(y.toBigInteger()) else x.compareTo(y, true)
                if (c != 0) return c
            }
            return ra.size - rb.size
        }
    }
}
