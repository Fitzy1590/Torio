package com.fitzy.torio.net

import com.fitzy.torio.AppContainer
import com.fitzy.torio.data.BookEntity
import com.fitzy.torio.data.TrackEntity
import kotlinx.serialization.json.*

/** Turns a picked source into a saved book with playable tracks. Blocking: call from Dispatchers.IO. */
class BookRepository(private val c: AppContainer) {
    private val torbox = TorBoxApiClient(c.http) { c.settings.torboxKey }
    private val index = IndexSearchClient(c.http)

    fun search(q: String): Pair<List<SourceResult>, List<String>> {
        com.fitzy.torio.torrent.TorrentUri.parseMagnet(q)?.let { m ->
            return listOf(SourceResult("mag:${m.hash}", Provider.MAGNET, m.name, 0, SourceParser.parseCodec(m.name), 0, 0, false, m.hash, magnet = m.uri)) to emptyList()
        }
        com.fitzy.torio.search.SearchLog.log { "search query='$q' torboxKey=${c.settings.torboxKey.isNotBlank()}" }
        // Without a key only the direct sources (Full Length Audiobooks, Internet Archive) can play anything.
        val keyed = c.settings.torboxKey.isNotBlank()
        // Providers run side by side, so a search takes as long as the slowest one rather than the sum of all of them.
        val pool = java.util.concurrent.Executors.newCachedThreadPool()
        fun provider(name: String, block: () -> List<SourceResult>) =
            pool.submit(java.util.concurrent.Callable { runCatching { com.fitzy.torio.search.SearchLog.timed(name, List<SourceResult>::size, block) } })
        val queries = if (!keyed) emptyList() else listOfNotNull(q, "$q Unabridged", q.takeIf { Regex("""[0-9]{9,13}X?|B[0-9A-Z]{9}""").matches(it.trim()) }?.trim()).distinct()
        com.fitzy.torio.search.SearchLog.log { "index variants=$queries" }
        val cloudJob = if (!keyed) null else pool.submit(java.util.concurrent.Callable { com.fitzy.torio.search.SearchLog.timed("TorBox cloud", { r: Pair<List<SourceResult>, List<String>> -> r.first.size }) { torbox.searchCloud(q) } })
        val indexJobs = queries.map { qq -> pool.submit(java.util.concurrent.Callable { index.search(qq) }) }
        val abbJob = if (!keyed) null else provider("AudiobookBay") { com.fitzy.torio.search.AudiobookBayScraper(c.http) { c.settings.abbUrl }.search(q) }
        val flaJob = provider("Full Length Audiobooks") { com.fitzy.torio.search.FullLengthAudiobooksScraper(c.http).search(q) }
        val iaJob = provider("Internet Archive") { com.fitzy.torio.search.InternetArchiveClient(c.http).search(q) }
        pool.shutdown()
        val errors = mutableListOf<String>()
        val cloud = cloudJob?.get()?.let { errors += it.second; it.first } ?: emptyList<SourceResult>().also { errors += "Add your TorBox key in Settings for torrent results" }
        val pairs = indexJobs.map { it.get() }
        val indexFound = pairs.flatMap { it.first }
        errors += pairs.flatMap { it.second }.distinct()
        val abb = abbJob?.get()?.getOrElse { errors += "AudiobookBay: ${it.message}"; emptyList() }.orEmpty()
        val found = indexFound + abb
        val cached = if (!keyed) emptySet() else runCatching { com.fitzy.torio.search.SearchLog.timed("TorBox cache check", Set<String>::size) { torbox.cachedHashes(found.mapNotNull { it.hash }.distinct()) } }
            .getOrElse { errors += "TorBox cache check: ${it.message}"; emptySet() }
        val fla = flaJob.get().getOrElse { errors += "Full Length Audiobooks: ${it.message}"; emptyList() }
        val ia = iaJob.get().getOrElse { errors += "Internet Archive: ${it.message}"; emptyList() }
        val mine = cloud.mapNotNull { it.hash }.toSet()
        val fresh = found.filter { it.hash !in mine }.map { if (it.hash in cached) it.copy(cached = true) else it }
        val all = (cloud + com.fitzy.torio.search.SearchRanker.relevant(fresh + fla, q) + ia).filter { it.sizeBytes == 0L || it.sizeBytes > 5L shl 20 }
        val rows = com.fitzy.torio.search.SearchRanker.rank(all, q).flatMap { listOf(it.best) + it.alternates }
        com.fitzy.torio.search.SearchLog.log { "found=${found.size + fla.size + ia.size + cloud.size} shown=${rows.size}" }
        rows.take(10).forEach { r -> com.fitzy.torio.search.SearchLog.log { com.fitzy.torio.search.SearchLog.row(r, com.fitzy.torio.search.SearchRanker.score(r, q)) } }
        return rows to errors
    }

    /** Creates the book + track rows and returns its id. */
    suspend fun saveSource(s: SourceResult): String {
        val dao = c.db.bookDao()
        val id = s.hash?.takeIf { it.isNotBlank() } ?: s.id
        var size = s.sizeBytes
        val old = dao.book(id)
        val oldTracks = if (old != null) dao.tracks(id) else emptyList()
        // Downloaded (fully or partly): keep the rows as they are, or the local files would be forgotten.
        if (oldTracks.any { it.localPath != null }) return id
        val tracks: List<TrackEntity> = when {
            s.magnet != null -> {
                val m = com.fitzy.torio.torrent.TorrentUri.parseMagnet(s.magnet) ?: error("Not a valid magnet link")
                val files = c.torrent.open(m).files.filter { isAudioFile(it.path) }.sortedWith { a, b -> collate(a.path, b.path) }
                if (files.isEmpty()) error("No audio files found in this torrent")
                size = files.sumOf { it.size }
                files.mapIndexed { i, f -> TrackEntity(id, i, f.path.substringAfterLast('/').substringBeforeLast('.'), com.fitzy.torio.torrent.TorrentUri.track(m.hash, f.index, m.uri)) }
            }
            s.parts.size > 1 -> s.parts.mapIndexed { i, u -> TrackEntity(id, i, "Part ${i + 1}", u) }
            s.directUrl != null -> listOf(TrackEntity(id, 0, s.title, s.directUrl))
            else -> {
                val t = torbox.ensureInAccount(s.hash!!, s.title, s.usenet, s.nzbUrl, s.torboxId)
                val files = t.files.filter { isAudioFile(it.name) }.sortedWith(naturalOrder())
                if (files.isEmpty()) error("No audio files found in this source (${t.files.size} files: ${t.files.take(3).joinToString { it.name.takeLast(30) }})")
                files.mapIndexed { i, f -> TrackEntity(id, i, f.name.substringBeforeLast('.'), "torbox://${t.id}/${f.id}${if (s.usenet) "?u=1" else ""}") }
            }
        }
        if (tracks.isEmpty()) error("No audio files found in this source")
        val title = cleanTitle(s.title)
        val (author, cover) = lookupCover(title)
        dao.upsertBook(BookEntity(id, title, author.ifBlank { old?.author.orEmpty() }, cover ?: old?.coverUrl, s.codec, s.bitrateKbps, size, addedAt = old?.addedAt ?: System.currentTimeMillis()))
        dao.upsertTracks(tracks.map { t -> t.copy(durationMs = oldTracks.getOrNull(t.idx)?.durationMs ?: 0) })
        return id
    }

    /** Fills in a missing cover/author for an already-saved book. Returns the cover url if one was found. */
    suspend fun backfillCover(b: com.fitzy.torio.data.BookEntity): String? {
        if (b.coverUrl != null) return null
        val (author, cover) = lookupCover(b.title)
        if (cover == null && (author.isBlank() || b.author.isNotBlank())) return null
        c.db.bookDao().setCover(b.id, cover, author)
        return cover
    }

    /** Best-effort author + cover (title only is sent): iTunes audiobooks first, then Open Library. Returns "" / null on failure. */
    private fun lookupCover(title: String): Pair<String, String?> {
        val parts = title.replace(Regex("""[\[(].*?[\])]"""), " ")
            .replace(Regex("""(?i)\b(unabridged|abridged|audiobook|fully chaptered|chapterized|chaptered|easier listen|m4b|mp3|flac|\d+\s?kbps)\b"""), " ")
            .split(Regex("""\s+-\s+""")).map { it.replace(Regex("""\s+"""), " ").trim(' ', '-') }.filter { it.isNotBlank() }
        val queries = listOfNotNull(parts.joinToString(" "), parts.drop(1).firstOrNull(), parts.firstOrNull()).distinct().filter { it.isNotBlank() }
        var author = ""
        for (q in queries) itunes(q)?.let { (a, cv) -> if (author.isBlank()) author = a; if (cv != null) return author to cv }
        for (q in queries) openLibrary(q)?.let { (a, cv) -> if (author.isBlank()) author = a; if (cv != null) return author to cv }
        return author to null
    }

    private fun getJson(url: String): JsonObject? = runCatching {
        c.http.newCall(okhttp3.Request.Builder().url(url).build()).execute().use {
            if (!it.isSuccessful) null else Json.parseToJsonElement(it.body?.string().orEmpty()).jsonObject
        }
    }.getOrNull()

    private fun itunes(q: String): Pair<String, String?>? {
        val url = "https://itunes.apple.com/search?media=audiobook&limit=1&term=" + java.net.URLEncoder.encode(q, "UTF-8")
        val r = getJson(url)?.get("results")?.jsonArray?.firstOrNull()?.jsonObject ?: return null
        val art = r["artworkUrl100"]?.jsonPrimitive?.contentOrNull?.replace("100x100bb", "600x600bb")
        return r["artistName"]?.jsonPrimitive?.contentOrNull.orEmpty() to art
    }

    private fun openLibrary(q: String): Pair<String, String?>? {
        val url = "https://openlibrary.org/search.json?limit=1&fields=cover_i,author_name&q=" + java.net.URLEncoder.encode(q, "UTF-8")
        val doc = getJson(url)?.get("docs")?.jsonArray?.firstOrNull()?.jsonObject ?: return null
        val cover = doc["cover_i"]?.jsonPrimitive?.longOrNull?.let { "https://covers.openlibrary.org/b/id/$it-L.jpg" }
        return doc["author_name"]?.jsonArray?.firstOrNull()?.jsonPrimitive?.contentOrNull.orEmpty() to cover
    }

    private fun naturalOrder() = Comparator<TorBoxFile> { a, b -> collate(a.name, b.name) }
    private fun collate(a: String, b: String): Int {
        val ra = Regex("""\d+|\D+""").findAll(a).map { it.value }.toList()
        val rb = Regex("""\d+|\D+""").findAll(b).map { it.value }.toList()
        for (i in 0 until minOf(ra.size, rb.size)) {
            val x = ra[i]; val y = rb[i]
            val c = if (x[0].isDigit() && y[0].isDigit()) x.toBigInteger().compareTo(y.toBigInteger()) else x.compareTo(y, true)
            if (c != 0) return c
        }
        return ra.size - rb.size
    }
    private fun cleanTitle(t: String) = t.replace(Regex("""[._]"""), " ").replace(Regex("""\s+"""), " ").trim()
}
