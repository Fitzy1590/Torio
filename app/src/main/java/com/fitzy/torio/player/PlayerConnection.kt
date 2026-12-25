package com.fitzy.torio.player

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.media3.common.*
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.fitzy.torio.AppContainer
import com.fitzy.torio.audio.Chapter
import com.fitzy.torio.torrent.StreamChapterParser
import com.fitzy.torio.torrent.TorrentUri
import com.fitzy.torio.audio.FileSource
import com.fitzy.torio.audio.M4bChapterParser
import com.fitzy.torio.audio.seek.UndoJumpController
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.*
import java.io.File

data class PlayerUi(
    val bookId: String? = null,
    val title: String = "",
    val author: String = "",
    val coverUrl: String? = null,
    val isPlaying: Boolean = false,
    val trackIndex: Int = 0,
    val trackTitles: List<String> = emptyList(),
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val speed: Float = 1f,
    val dsp: Boolean = true,
    val skipSilence: Boolean = false,
    val isolate: Boolean = false,
    /** Embedded M4B / CUE chapters on the whole-book timeline; empty = use trackTitles as chapters. */
    val chapters: List<Chapter> = emptyList(),
    val bookPositionMs: Long = 0,
    val bookDurationMs: Long = 0,
    val undoVisible: Boolean = false,
    val sleepLeftMs: Long = 0,
    /** Why playback stopped, if it failed. */
    val error: String? = null,
)

/** 0.05 steps within 0.5-3.5, so 1.25x stays 1.25x. */
internal fun snapSpeed(s: Float): Float = (Math.round(s * 20) / 20f).coerceIn(0.5f, 3.5f)

/** UI-side handle to the service's player. All UI state flows from here. */
class PlayerConnection(private val ctx: Context, private val c: AppContainer) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var controller: MediaController? = null
    private val pending = mutableListOf<(MediaController) -> Unit>()
    private val _ui = MutableStateFlow(PlayerUi(speed = c.settings.speed, dsp = c.settings.dspOn, skipSilence = c.settings.skipSilence, isolate = c.settings.voiceIsolate))
    val ui = _ui.asStateFlow()
    private var meta = Triple("", "", null as String?)
    private var titles = emptyList<String>()
    private var bookId: String? = null
    private var chapters = emptyList<Chapter>()
    private var openSeq = 0
    private var streamChapterJob: kotlinx.coroutines.Job? = null
    private var trackDurs = emptyList<Long>()
    private val undo = UndoJumpController()
    private var undoHide: Job? = null

    init {
        val token = SessionToken(ctx, ComponentName(ctx, Media3AudioService::class.java))
        val f = MediaController.Builder(ctx, token).buildAsync()
        f.addListener({
            val mc = runCatching { f.get() }.getOrNull() ?: return@addListener
            if (!scope.isActive) { mc.release(); return@addListener }
            controller = mc
            mc.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) = refresh()
            })
            pending.forEach { it(mc) }; pending.clear(); refresh()
        }, MoreExecutors.directExecutor())
        scope.launch { while (isActive) { refresh(); delay(500) } }
    }

    private fun withController(block: (MediaController) -> Unit) {
        controller?.let(block) ?: pending.add(block)
    }

    private fun refresh() {
        val mc = controller ?: return
        // Durations are only known once a track loads; fill them in so the whole-book timeline is right on first play.
        val i = mc.currentMediaItemIndex
        if (mc.duration > 0 && mc.currentMediaItem?.mediaId?.substringBefore('#') == bookId && trackDurs.getOrNull(i) == 0L)
            trackDurs = trackDurs.toMutableList().also { it[i] = mc.duration }
        _ui.value = _ui.value.copy(
            error = mc.playerError?.let { "Playback failed (${it.errorCodeName}). Tap play to retry." },
            bookId = bookId, title = meta.first, author = meta.second, coverUrl = meta.third,
            isPlaying = mc.isPlaying, trackIndex = mc.currentMediaItemIndex, trackTitles = titles,
            positionMs = mc.currentPosition.coerceAtLeast(0), durationMs = mc.duration.coerceAtLeast(0),
            speed = mc.playbackParameters.speed,
            sleepLeftMs = mc.sessionExtras.getLong("sleepLeft", 0),
            chapters = chapters, bookPositionMs = bookPos(mc), bookDurationMs = bookDur(mc),
        )
    }

    private fun priorMs(idx: Int): Long? =
        if (idx == 0) 0 else trackDurs.take(idx).takeIf { it.size == idx && it.all { d -> d > 0 } }?.sum()
    private fun bookPos(mc: MediaController) = (priorMs(mc.currentMediaItemIndex) ?: 0) + mc.currentPosition.coerceAtLeast(0)
    private fun bookDur(mc: MediaController): Long =
        if (trackDurs.size > 1 && trackDurs.all { it > 0 }) trackDurs.sum() else mc.duration.coerceAtLeast(0)

    /** Loads a saved book at its saved position. [play] false = ready but paused. */
    suspend fun open(id: String, play: Boolean, startTrack: Int? = null, startMs: Long? = null) {
        val seq = ++openSeq   // a later open() wins; this one must not load its items over it
        val dao = c.db.bookDao()
        val book = dao.book(id) ?: return
        val tracks = dao.tracks(id)
        if (tracks.isEmpty()) return
        val saved = c.sync.progressFor(id)
        val idx = startTrack ?: saved?.trackIndex?.takeIf { !saved.finished } ?: 0
        val pos = startMs ?: saved?.positionMs?.takeIf { !saved.finished } ?: 0
        if (seq != openSeq) return
        if (id != bookId) { while (undo.undo() != null) {}; _ui.value = _ui.value.copy(undoVisible = false) }   // jumps belong to one book
        bookId = id; meta = Triple(book.title, book.author, book.coverUrl); titles = tracks.map { it.title }
        trackDurs = tracks.map { it.durationMs }
        chapters = emptyList()
        val loaded = withContext(Dispatchers.IO) { loadChapters(tracks.map { it.localPath }, tracks.map { it.durationMs }) }
        if (seq != openSeq) return
        chapters = loaded
        streamChapterJob?.cancel()
        val tr = tracks.singleOrNull()?.takeIf { chapters.isEmpty() && (it.localPath == null || !File(it.localPath!!).exists()) }?.let { TorrentUri.parseTrack(it.remoteUrl) }
        if (tr != null) streamChapterJob = scope.launch(Dispatchers.IO) {   // magnet-streamed M4B: chapters from the partial file, before the download ends
            runCatching {
                c.torrent.ensureStarted(tr.hash, tr.magnet)
                val l = c.torrent.layout(tr.hash, tr.fileIndex)
                val ch = StreamChapterParser(l.file, l.offset, l.pieceLength, l.size, c.torrent.source(tr.hash)).await()
                if (ch.size > 1 && bookId == id) chapters = ch
            }
        }
        val items = tracks.map { t ->
            val uri = t.localPath?.takeIf { File(it).exists() }?.let { Uri.fromFile(File(it)) } ?: Uri.parse(t.remoteUrl)
            MediaItem.Builder().setMediaId("$id#${t.idx}").setUri(uri)
                .setMediaMetadata(MediaMetadata.Builder().setTitle(t.title).setArtist(book.author).setAlbumTitle(book.title)
                    .setArtworkUri(book.coverUrl?.let(Uri::parse)).build()).build()
        }
        withController { mc ->
            mc.setMediaItems(items, idx.coerceIn(0, items.lastIndex), pos)
            mc.setPlaybackParameters(PlaybackParameters(c.settings.speed, 1f))
            mc.sendCustomCommand(SILENCE_CMD, android.os.Bundle().apply { putBoolean("on", c.settings.skipSilence) })
            mc.prepare(); mc.playWhenReady = play
        }
        c.settings.lastBookId = id
    }

    /** Unloads the current book (it was deleted), so the progress saver cannot write it back. */
    fun close() {
        openSeq++
        streamChapterJob?.cancel()
        bookId = null; meta = Triple("", "", null); titles = emptyList(); chapters = emptyList(); trackDurs = emptyList()
        while (undo.undo() != null) {}
        _ui.value = _ui.value.copy(bookId = null, undoVisible = false)
        withController { it.stop(); it.clearMediaItems() }
    }

    fun release() {
        scope.cancel()
        controller?.release(); controller = null
    }

    /** Embedded M4B chapters (one local file) or a CUE sheet next to local MP3s. Never throws; empty if none. */
    private fun loadChapters(paths: List<String?>, durs: List<Long>): List<Chapter> = runCatching {
        val files = paths.map { it?.let(::File)?.takeIf { f -> f.exists() } }
        if (files.any { it == null }) return@runCatching emptyList<Chapter>()
        if (files.size == 1) {
            val ch = java.io.RandomAccessFile(files[0]!!, "r").use { M4bChapterParser.parse(FileSource(it)) }
            if (ch.size > 1) return@runCatching ch
        }
        val cue = files[0]!!.parentFile?.listFiles { f -> f.extension.equals("cue", true) }?.firstOrNull()
        if (cue != null) M4bChapterParser.parseCue(cue.readText(), durs) else emptyList()
    }.getOrDefault(emptyList())

    /** Cover found after the book was already opened. */
    fun updateCover(id: String, url: String?) { if (bookId == id) meta = meta.copy(third = url) }

    /** Auto-resume on launch: reopens the most recently played unfinished book at its exact position. */
    suspend fun autoResume() {
        val p = c.sync.latestProgress() ?: return
        if (p.finished || !c.settings.autoResume || _ui.value.bookId != null) return
        open(p.bookId, play = true)
    }

    fun toggle() = withController {
        if (it.isPlaying) it.pause() else {
            if (it.playbackState == Player.STATE_IDLE) it.prepare()          // after an error play() alone does nothing
            if (it.playbackState == Player.STATE_ENDED) it.seekTo(0, 0)
            it.play()
        }
    }
    private fun key(idx: Int, ms: Long) = (idx.toLong() shl 40) or ms
    /** User-driven seek: remembers where we were so Undo Jump can return. */
    private fun jump(mc: MediaController, idx: Int, ms: Long) {
        if (undo.onSeek(key(mc.currentMediaItemIndex, mc.currentPosition.coerceAtLeast(0)), key(idx, ms))) {
            _ui.value = _ui.value.copy(undoVisible = true)
            undoHide?.cancel()
            undoHide = scope.launch { delay(8_000); _ui.value = _ui.value.copy(undoVisible = false) }
        }
        mc.seekTo(idx, ms)
    }
    fun undoJump() = withController { mc ->
        undo.undo()?.let { mc.seekTo((it shr 40).toInt(), it and ((1L shl 40) - 1)) }
        _ui.value = _ui.value.copy(undoVisible = false)
    }
    fun seekTo(ms: Long) = withController { jump(it, it.currentMediaItemIndex, ms) }
    /** Seek on the whole-book timeline (used by chapters and the whole-book scrubber). */
    fun seekBook(ms: Long) = withController { mc ->
        var rem = ms; var i = 0
        while (i < trackDurs.lastIndex && trackDurs[i] > 0 && rem >= trackDurs[i]) { rem -= trackDurs[i]; i++ }
        jump(mc, i, rem)
    }
    fun skip(deltaMs: Long) = withController { mc ->
        val to = mc.currentPosition + deltaMs
        val prev = mc.currentMediaItemIndex - 1
        val prevDur = trackDurs.getOrNull(prev) ?: 0L
        val dur = mc.duration
        when {
            to < 0 && prevDur > 0 -> mc.seekTo(prev, (prevDur + to).coerceAtLeast(0))   // back into the previous file
            dur > 0 && to >= dur && mc.hasNextMediaItem() -> mc.seekTo(mc.currentMediaItemIndex + 1, to - dur)
            else -> mc.seekTo(to.coerceAtLeast(0))
        }
    }
    fun selectTrack(i: Int) = withController { jump(it, i, 0) }
    fun setSpeed(s: Float) {
        val v = snapSpeed(s)
        c.settings.speed = v
        withController { it.setPlaybackParameters(PlaybackParameters(v, 1f)) }
    }
    fun setDsp(on: Boolean) {
        c.settings.dspOn = on
        _ui.value = _ui.value.copy(dsp = on)
        // Service reads the setting on session (re)attach; nudge it with a custom no-op via restart of effects.
        withController { it.sendCustomCommand(DSP_CMD, android.os.Bundle().apply { putBoolean("on", on) }) }
    }

    fun setIsolate(on: Boolean) {
        c.settings.voiceIsolate = on
        _ui.value = _ui.value.copy(isolate = on)
        withController { it.sendCustomCommand(ISOLATE_CMD, android.os.Bundle().apply { putBoolean("on", on) }) }
    }

    fun setSleep(minutes: Int) =
        withController { it.sendCustomCommand(SLEEP_CMD, android.os.Bundle().apply { putInt("min", minutes) }) }

    fun setSkipSilence(on: Boolean) {
        c.settings.skipSilence = on
        _ui.value = _ui.value.copy(skipSilence = on)
        withController { it.sendCustomCommand(SILENCE_CMD, android.os.Bundle().apply { putBoolean("on", on) }) }
    }

    companion object {
        val SILENCE_CMD = androidx.media3.session.SessionCommand("torio.silence", android.os.Bundle.EMPTY)
        val SLEEP_CMD = androidx.media3.session.SessionCommand("torio.sleep", android.os.Bundle.EMPTY)
        val ISOLATE_CMD = androidx.media3.session.SessionCommand("torio.isolate", android.os.Bundle.EMPTY)
        val DSP_CMD = androidx.media3.session.SessionCommand("torio.dsp", android.os.Bundle.EMPTY)
    }
}
