package com.fitzy.torio.torrent

import java.net.URLDecoder
import java.net.URLEncoder

/** A magnet link the user supplied. [hash] is the 40-char lowercase hex info-hash. */
data class MagnetLink(val hash: String, val name: String, val uri: String)

/** Pure helpers (no Android types) so they unit-test on the JVM. */
object TorrentUri {
    private const val B32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    fun parseMagnet(raw: String): MagnetLink? {
        val uri = raw.trim()
        if (!uri.startsWith("magnet:?", ignoreCase = true)) return null
        val btih = Regex("""(?i)[?&]xt=urn:btih:([a-z0-9]+)""").find(uri)?.groupValues?.get(1) ?: return null
        val hash = when {
            btih.length == 40 && btih.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' } -> btih.lowercase()
            btih.length == 32 -> base32ToHex(btih.uppercase()) ?: return null
            else -> return null
        }
        val dn = Regex("""[?&]dn=([^&]+)""").find(uri)?.groupValues?.get(1)?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }
        return MagnetLink(hash, dn?.takeIf { it.isNotBlank() } ?: hash, uri)
    }

    private fun base32ToHex(s: String): String? {
        var bits = 0; var acc = 0
        val sb = StringBuilder()
        for (ch in s) {
            val v = B32.indexOf(ch); if (v < 0) return null
            acc = (acc shl 5) or v; bits += 5
            if (bits >= 8) { bits -= 8; sb.append("%02x".format((acc shr bits) and 0xFF)) }
        }
        return sb.toString().takeIf { it.length == 40 }
    }

    /** Track URL stored in Room. It carries the magnet so the torrent can be re-added after an app restart. */
    fun track(hash: String, fileIndex: Int, magnet: String) = "torrent://$hash/$fileIndex?m=${URLEncoder.encode(magnet, "UTF-8")}"

    data class Track(val hash: String, val fileIndex: Int, val magnet: String)

    fun parseTrack(url: String): Track? {
        val m = Regex("""^torrent://([0-9a-f]{40})/(\d+)\?m=(.+)$""").find(url) ?: return null
        return Track(m.groupValues[1], m.groupValues[2].toInt(), URLDecoder.decode(m.groupValues[3], "UTF-8"))
    }
}

/** What the engine must expose so the reader can wait for data. Faked in tests. */
interface PieceSource {
    fun havePiece(piece: Int): Boolean
    /** Ask for [count] pieces starting at [from] to be fetched first (streaming window). */
    fun prefetch(from: Int, count: Int)
}

object PieceMath {
    /** Index (over the whole torrent) of the piece holding byte [pos] of a file that starts at [fileOffset]. */
    fun pieceAt(fileOffset: Long, pieceLength: Int, pos: Long): Int = ((fileOffset + pos) / pieceLength).toInt()

    /** Pieces that hold bytes [pos, pos+len) of the file. */
    fun pieceRange(fileOffset: Long, pieceLength: Int, pos: Long, len: Long): IntRange =
        pieceAt(fileOffset, pieceLength, pos)..pieceAt(fileOffset, pieceLength, pos + maxOf(len, 1) - 1)

    /** Bytes readable from [pos] before the next piece boundary. */
    fun bytesLeftInPiece(fileOffset: Long, pieceLength: Int, pos: Long): Long = pieceLength - ((fileOffset + pos) % pieceLength)

    /** Blocks until [piece] is present. False on timeout. Sleeps in 100 ms steps. */
    fun await(src: PieceSource, piece: Int, timeoutMs: Long, sleep: (Long) -> Unit = { Thread.sleep(it) }, now: () -> Long = System::currentTimeMillis): Boolean {
        val end = now() + timeoutMs
        while (!src.havePiece(piece)) {
            if (now() >= end) return false
            sleep(100)
        }
        return true
    }
}
