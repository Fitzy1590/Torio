package com.fitzy.torio.sync

import com.fitzy.torio.data.*
import com.fitzy.torio.net.AudiobookshelfClient
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

/** [block]'s result if it arrives within [ms], else null. [block] keeps running in this scope, so blocking calls cannot stall the caller. */
internal suspend fun <T> CoroutineScope.answerWithin(ms: Long, block: suspend () -> T): T? {
    val job = async(Dispatchers.IO) { block() }
    return withTimeoutOrNull(ms) { job.await() }
}

object AbsMerge {
    /** Maps a whole-book position onto (track index, position in track); null if any track length is unknown. */
    fun locate(durs: List<Long>, absMs: Long): Pair<Int, Long>? {
        if (durs.isEmpty() || durs.any { it <= 0 }) return null
        var rem = absMs.coerceAtLeast(0)
        for ((i, d) in durs.withIndex()) { if (rem < d || i == durs.lastIndex) return i to rem.coerceAtMost(d); rem -= d }
        return null
    }
    /** Newest update wins; on a tie the further position wins. */
    fun remoteWins(localUpdated: Long, localPos: Long, remoteUpdated: Long, remotePos: Long) =
        remoteUpdated > localUpdated || (remoteUpdated == localUpdated && remotePos > localPos)
}

/**
 * Two-way progress sync with Audiobookshelf, layered over the local SyncRepository (Room stays the source of truth, so
 * listening works offline). A 10 s heartbeat pushes changed progress over REST; failures stay queued and retry.
 * Pull happens when a book is opened (progressFor); a Socket.IO listener applies progress made on other devices to Room (the player is not moved mid-playback). Inactive until server URL + token are set in Settings.
 */
class AudiobookshelfSyncManager(
    private val local: SyncRepository, private val books: BookDao, private val client: AudiobookshelfClient,
    private val settings: Settings, private val scope: CoroutineScope, http: okhttp3.OkHttpClient,
) : SyncRepository by local {
    private val dirty = ConcurrentHashMap<String, ProgressEntity>()
    private val noMatch = ConcurrentHashMap.newKeySet<String>()

    private val socket = AudiobookshelfWebSocketClient(http, client, { settings.absUrl }, { settings.absToken }, ::onRemote)

    init {
        scope.launch {
            while (isActive) {
                runCatching { socket.ensure() }
                runCatching { flush() }
                delay(10_000)
            }
        }
    }

    /** Another device moved this book: store it in Room if it is newer and not just our own push echoing back. */
    private fun onRemote(e: SocketIo.ItemProgress) {
        scope.launch(Dispatchers.IO) {
            runCatching {
                val b = books.books().first().firstOrNull { settings.absItem(it.id) == e.itemId } ?: return@runCatching
                val l = local.progressFor(b.id)
                if (l != null && kotlin.math.abs((e.remote.currentSec * 1000).toLong() - l.totalPositionMs) < 5_000) return@runCatching
                apply(b.id, l, e.remote)
            }
        }
    }

    override suspend fun saveProgress(p: ProgressEntity) {
        local.saveProgress(p)
        if (client.configured()) dirty[p.bookId] = p
    }

    override suspend fun progressFor(bookId: String): ProgressEntity? {
        val l = local.progressFor(bookId)
        if (!client.configured()) return l
        // Blocking HTTP ignores cancellation, so wait on a separate job: an unreachable server must not delay opening a book.
        return runCatching { scope.answerWithin(4_000) { pull(bookId, l) } }.getOrElse { if (it is CancellationException) throw it; null } ?: l
    }

    private suspend fun itemFor(bookId: String): String? = withContext(Dispatchers.IO) {
        settings.absItem(bookId) ?: run {
            if (bookId in noMatch) return@run null
            val title = books.book(bookId)?.title ?: return@run null
            client.findItem(title)?.also { settings.setAbsItem(bookId, it) } ?: run { noMatch += bookId; null }
        }
    }

    private suspend fun pull(bookId: String, l: ProgressEntity?): ProgressEntity? = withContext(Dispatchers.IO) {
        val item = itemFor(bookId) ?: return@withContext l
        val r = client.progress(item) ?: return@withContext l
        apply(bookId, l, r)
    }

    private suspend fun apply(bookId: String, l: ProgressEntity?, r: AudiobookshelfClient.Remote): ProgressEntity? {
        val ms = (r.currentSec * 1000).toLong()
        if (l != null && !AbsMerge.remoteWins(l.updatedAt, l.totalPositionMs, r.lastUpdateMs, ms)) return l
        val tracks = books.tracks(bookId)
        val (idx, pos) = AbsMerge.locate(tracks.map { it.durationMs }, ms) ?: return l
        val total = tracks.sumOf { it.durationMs }
        local.applyRemote(ProgressEntity(bookId, idx, pos, ms, total, if (total > 0) (ms * 100 / total).toInt().coerceIn(0, 100) else 0, r.finished, r.lastUpdateMs, "abs"))
        return local.progressFor(bookId)
    }

    private suspend fun flush() {
        if (!client.configured()) return
        if (dirty.isEmpty()) local.pendingChanges(settings.absLastSync).forEach { dirty.putIfAbsent(it.bookId, it) }
        var synced = settings.absLastSync
        var failed = false
        for ((id, p) in dirty.entries.toList()) {
            if (p.deviceId == "abs") { dirty.remove(id, p); continue }
            val item = if (p.totalDurationMs > 0) itemFor(id) else null
            if (item == null) { dirty.remove(id, p); continue }
            // One rejected book must not block the rest of the queue.
            runCatching { withContext(Dispatchers.IO) { client.push(item, p.totalPositionMs / 1000.0, p.totalDurationMs / 1000.0, p.finished) } }
                .onSuccess { dirty.remove(id, p); synced = maxOf(synced, p.updatedAt) }
                .onFailure { if (it is CancellationException) throw it; failed = true }
        }
        if (!failed) settings.absLastSync = synced   // after a restart, failed pushes are replayed
    }
}
