package com.fitzy.torio.torrent

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.IOException
import java.io.InterruptedIOException
import java.io.RandomAccessFile

/** Reads `torrent://<hash>/<file>?m=<magnet>` straight from the downloading file, waiting for each piece. In-process: no network port is opened. */
@UnstableApi
class TorrentDataSource(private val engine: TorrentStreamEngine) : BaseDataSource(true) {
    private var uri: Uri? = null
    private var raf: RandomAccessFile? = null
    private var layout: TorrentStreamEngine.FileLayout? = null
    private var src: PieceSource? = null
    private var pos = 0L
    private var remaining = 0L
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        val t = TorrentUri.parseTrack(dataSpec.uri.toString()) ?: throw IOException("Bad torrent address")
        try { engine.ensureStarted(t.hash, t.magnet) } catch (e: IllegalStateException) { throw IOException(e.message, e) }
        val l = engine.layout(t.hash, t.fileIndex)
        if (dataSpec.position > l.size) throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        layout = l; src = engine.source(t.hash); pos = dataSpec.position
        remaining = if (dataSpec.length == C.LENGTH_UNSET.toLong()) l.size - pos else minOf(dataSpec.length, l.size - pos)
        opened = true
        transferStarted(dataSpec)
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val l = layout!!; val s = src!!
        val piece = PieceMath.pieceAt(l.offset, l.pieceLength, pos)
        s.prefetch(piece, PREFETCH_PIECES)
        if (!PieceMath.await(s, piece, STALL_MS)) throw IOException("Torrent stalled: no peers are sending piece $piece")
        if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
        val n = minOf(length.toLong(), remaining, PieceMath.bytesLeftInPiece(l.offset, l.pieceLength, pos)).toInt()
        val f = raf ?: RandomAccessFile(l.file, "r").also { raf = it }
        f.seek(pos)
        val k = f.read(buffer, offset, n)
        if (k < 0) throw IOException("Unexpected end of torrent file")
        pos += k; remaining -= k
        bytesTransferred(k)
        return k
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        raf?.close(); raf = null; uri = null
        if (opened) { opened = false; transferEnded() }
    }

    private companion object { const val PREFETCH_PIECES = 8; const val STALL_MS = 120_000L }
}

/** Sends `torrent://` to [torrent] and everything else to [web]. */
@UnstableApi
class RoutingDataSource(private val web: DataSource, private val torrent: DataSource) : DataSource {
    private var active: DataSource? = null
    override fun addTransferListener(transferListener: TransferListener) { web.addTransferListener(transferListener); torrent.addTransferListener(transferListener) }
    override fun open(dataSpec: DataSpec): Long { val d = if (dataSpec.uri.scheme == "torrent") torrent else web; active = d; return d.open(dataSpec) }
    override fun read(buffer: ByteArray, offset: Int, length: Int) = active!!.read(buffer, offset, length)
    override fun getUri(): Uri? = active?.uri
    override fun getResponseHeaders(): Map<String, List<String>> = active?.responseHeaders ?: emptyMap()
    override fun close() { active?.close(); active = null }
}
