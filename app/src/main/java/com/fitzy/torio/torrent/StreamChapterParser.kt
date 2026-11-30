package com.fitzy.torio.torrent

import com.fitzy.torio.audio.ByteSource
import com.fitzy.torio.audio.Chapter
import com.fitzy.torio.audio.M4bChapterParser
import java.io.File
import java.io.RandomAccessFile

/**
 * Reads M4B chapters from a torrent file that is still downloading, reusing [M4bChapterParser]. It only touches bytes whose pieces
 * are present; when the parser needs bytes that are missing (e.g. `moov` at the end) it asks the engine to fetch exactly those
 * pieces first and tries again. No network port: it reads the file on disk.
 */
class StreamChapterParser(
    private val file: File, private val fileOffset: Long, private val pieceLength: Int, private val size: Long,
    private val src: PieceSource, private val maxFetchBytes: Long = 8L * 1024 * 1024,
) {
    private class Missing(val pos: Long, val len: Long) : Exception()

    private inner class Partial(private val f: RandomAccessFile) : ByteSource {
        override val size get() = this@StreamChapterParser.size
        override fun read(offset: Long, length: Int): ByteArray {
            val n = minOf(length.toLong(), (size - offset).coerceAtLeast(0)).toInt()
            if (n == 0) return ByteArray(0)
            if (PieceMath.pieceRange(fileOffset, pieceLength, offset, n.toLong()).any { !src.havePiece(it) }) throw Missing(offset, n.toLong())
            return ByteArray(n).also { f.seek(offset); f.readFully(it) }
        }
    }

    /** null = needs more data (fetch was requested); empty list = file has no chapters; otherwise the chapters. */
    fun tryParse(): List<Chapter>? = try {
        RandomAccessFile(file, "r").use { M4bChapterParser.parse(Partial(it)) }
    } catch (m: Missing) {
        if (m.len <= maxFetchBytes) { val r = PieceMath.pieceRange(fileOffset, pieceLength, m.pos, m.len); src.prefetch(r.first, r.last - r.first + 1) }
        null
    } catch (_: java.io.IOException) { null }

    /** Polls [tryParse] every [intervalMs] until it answers or [attempts] run out. Blocking; call off the main thread. */
    fun await(attempts: Int = 100, intervalMs: Long = 3_000, sleep: (Long) -> Unit = { Thread.sleep(it) }): List<Chapter> {
        repeat(attempts) { tryParse()?.let { return it }; sleep(intervalMs) }
        return emptyList()
    }
}
