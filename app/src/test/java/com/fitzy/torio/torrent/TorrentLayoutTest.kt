package com.fitzy.torio.torrent

import org.junit.Assert.*
import org.junit.Test

class TorrentLayoutTest {
    private val hex = "0123456789abcdef0123456789abcdef01234567"

    @Test fun parsesHexMagnetWithName() {
        val m = TorrentUri.parseMagnet("magnet:?xt=urn:btih:${hex.uppercase()}&dn=My+Book%20One&tr=udp%3A%2F%2Fx")!!
        assertEquals(hex, m.hash); assertEquals("My Book One", m.name)
    }

    @Test fun parsesBase32Magnet() {
        // 20 bytes of 0x00 -> 32 x 'A'
        val m = TorrentUri.parseMagnet("magnet:?xt=urn:btih:${"A".repeat(32)}")!!
        assertEquals("0".repeat(40), m.hash); assertEquals(m.hash, m.name)
    }

    @Test fun rejectsNonMagnetsAndBadHashes() {
        assertNull(TorrentUri.parseMagnet("hello"))
        assertNull(TorrentUri.parseMagnet("magnet:?xt=urn:btih:abc"))
        assertNull(TorrentUri.parseMagnet("magnet:?dn=x"))
    }

    @Test fun trackUrlRoundTrips() {
        val magnet = "magnet:?xt=urn:btih:$hex&dn=A&B"
        val t = TorrentUri.parseTrack(TorrentUri.track(hex, 7, magnet))!!
        assertEquals(Triple(hex, 7, magnet), Triple(t.hash, t.fileIndex, t.magnet))
        assertNull(TorrentUri.parseTrack("torbox://1/2"))
    }

    @Test fun pieceMathWithOffsetFile() {
        // piece length 100, file starts at byte 250 of the torrent
        assertEquals(2, PieceMath.pieceAt(250, 100, 0))
        assertEquals(50L, PieceMath.bytesLeftInPiece(250, 100, 0))
        assertEquals(100L, PieceMath.bytesLeftInPiece(250, 100, 50))
        assertEquals(2..4, PieceMath.pieceRange(250, 100, 0, 200))
        assertEquals(2..2, PieceMath.pieceRange(250, 100, 0, 1))
    }

    private class Fake(val have: MutableSet<Int> = mutableSetOf()) : PieceSource {
        var asked = -1 to 0
        override fun havePiece(piece: Int) = piece in have
        override fun prefetch(from: Int, count: Int) { asked = from to count }
    }

    @Test fun awaitReturnsWhenPieceArrives() {
        val f = Fake(); var t = 0L; var sleeps = 0
        val ok = PieceMath.await(f, 3, 5_000, sleep = { t += it; if (++sleeps == 3) f.have += 3 }, now = { t })
        assertTrue(ok); assertEquals(3, sleeps)
    }

    @Test fun awaitTimesOut() {
        var t = 0L
        assertFalse(PieceMath.await(Fake(), 1, 1_000, sleep = { t += it }, now = { t }))
        assertTrue(t >= 1_000)
    }
}
