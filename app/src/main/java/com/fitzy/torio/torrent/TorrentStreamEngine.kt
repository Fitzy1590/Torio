package com.fitzy.torio.torrent

import com.fitzy.torio.net.isAudioFile
import org.libtorrent4j.*
import java.io.File

/**
 * One libtorrent session for user-supplied magnets. Audio files download in piece order so playback can start
 * while the rest continues. Data lives under [root]/<hash>/. Not device-tested.
 */
class TorrentStreamEngine(private val root: File, private val seed: () -> Boolean) {
    data class FileEntry(val index: Int, val path: String, val size: Long)
    data class Meta(val hash: String, val name: String, val files: List<FileEntry>)
    class FileLayout(val file: File, val offset: Long, val size: Long, val pieceLength: Int)

    private var sm: SessionManager? = null
    private val infos = HashMap<String, TorrentInfo>()
    private val handles = HashMap<String, TorrentHandle>()
    private val done = HashSet<String>()   // torrent finished and released from the session; all data is on disk

    @Synchronized private fun session(): SessionManager = sm ?: SessionManager().also {
        it.start(); sm = it
        Thread({ reap() }, "torio-torrent-reaper").apply { isDaemon = true }.start()
    }

    @Synchronized fun stats() = "session=${sm != null}, active=${handles.size}, finished=${done.size}"

    fun dir(hash: String) = File(root, hash)

    private val fetchLocks = java.util.concurrent.ConcurrentHashMap<String, Any>()

    /**
     * Blocking (up to [timeoutSec] for metadata). Starts a sequential download of the audio files.
     * The network fetch holds only a per-torrent lock, so other torrents keep playing and reporting progress meanwhile.
     */
    fun open(m: MagnetLink, timeoutSec: Int = 60): Meta = synchronized(fetchLocks.getOrPut(m.hash) { Any() }) {
        val s = session()
        val cached = File(dir(m.hash), "meta.torrent")
        val ti = if (cached.exists()) TorrentInfo.bdecode(cached.readBytes()) else {
            val tmp = File(root, "tmp").apply { mkdirs() }
            val bytes = s.fetchMagnet(m.uri, timeoutSec, tmp) ?: error("Could not fetch torrent metadata (no peers found)")
            dir(m.hash).mkdirs(); cached.writeBytes(bytes)
            TorrentInfo.bdecode(bytes)
        }
        add(s, m, ti)
    }

    @Synchronized private fun add(s: SessionManager, m: MagnetLink, ti: TorrentInfo): Meta {
        val fs = ti.files()
        val files = (0 until ti.numFiles()).map { FileEntry(it, fs.filePath(it), fs.fileSize(it)) }
        if (m.hash !in handles) {
            val prio = Priority.array(Priority.IGNORE, ti.numFiles())
            files.forEach { if (isAudioFile(it.path)) prio[it.index] = Priority.DEFAULT }
            s.download(ti, dir(m.hash), null, prio, null, null)
            s.find(ti.infoHash())?.let { handles[m.hash] = it; it.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD) }
            done -= m.hash
        }
        infos[m.hash] = ti
        return Meta(m.hash, ti.name(), files)
    }

    /** Re-adds the torrent after an app restart (metadata comes from the cached .torrent, no network needed). */
    fun ensureStarted(hash: String, magnet: String) {
        if (synchronized(this) { hash in infos && (hash in handles || hash in done) }) return
        open(TorrentUri.parseMagnet(magnet) ?: error("Bad magnet link"))
    }

    @Synchronized fun layout(hash: String, fileIndex: Int): FileLayout {
        val ti = infos[hash] ?: error("Torrent not started")
        val fs = ti.files()
        return FileLayout(File(dir(hash), fs.filePath(fileIndex)), fs.fileOffset(fileIndex), fs.fileSize(fileIndex), ti.pieceLength())
    }

    @Synchronized fun source(hash: String): PieceSource {
        val h = handles[hash] ?: return object : PieceSource { // released = complete
            override fun havePiece(piece: Int) = true
            override fun prefetch(from: Int, count: Int) {}
        }
        val total = infos[hash]?.numPieces() ?: 0
        return object : PieceSource {
            override fun havePiece(piece: Int) = runCatching { h.havePiece(piece) }.getOrDefault(true)
            override fun prefetch(from: Int, count: Int) {
                runCatching { for (i in 0 until count) if (from + i < total) h.setPieceDeadline(from + i, 500 + i * 400) }
            }
        }
    }

    fun isFileComplete(hash: String, fileIndex: Int): Boolean {
        val l = layout(hash, fileIndex)
        val src = source(hash)
        return PieceMath.pieceRange(l.offset, l.pieceLength, 0, l.size).all { src.havePiece(it) }
    }

    /** 0..1 */
    @Synchronized fun fileProgress(hash: String, fileIndex: Int): Float {
        val h = handles[hash] ?: return 1f
        val size = infos[hash]?.files()?.fileSize(fileIndex) ?: return 0f
        return if (size <= 0) 1f else (runCatching { h.fileProgress()[fileIndex] }.getOrDefault(0L).toFloat() / size).coerceIn(0f, 1f)
    }

    /** Removes the torrent and its data (book deleted). */
    @Synchronized fun forget(hash: String) {
        handles.remove(hash)?.let { runCatching { sm?.remove(it) } }
        infos.remove(hash); done -= hash
        dir(hash).deleteRecursively()
    }

    /** Unless the user allows seeding, a finished torrent leaves the session; the files stay on disk. */
    private fun reap() {
        while (true) {
            try { Thread.sleep(10_000) } catch (_: InterruptedException) { return }
            if (seed()) continue
            synchronized(this) {
                for ((hash, h) in handles.toMap()) {
                    val st = runCatching { h.status().state() }.getOrNull()
                    if (st == TorrentStatus.State.FINISHED || st == TorrentStatus.State.SEEDING) {
                        runCatching { sm?.remove(h) }; handles.remove(hash); done += hash
                    }
                }
            }
        }
    }
}
