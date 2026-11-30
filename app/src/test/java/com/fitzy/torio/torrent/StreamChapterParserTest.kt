package com.fitzy.torio.torrent

import com.fitzy.torio.audio.Chapter
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer

class StreamChapterParserTest {
    private fun box(type: String, vararg body: ByteArray): ByteArray {
        val n = body.sumOf { it.size }
        return ByteBuffer.allocate(8 + n).putInt(8 + n).put(type.toByteArray(Charsets.ISO_8859_1)).also { b -> body.forEach { b.put(it) } }.array()
    }
    private fun i32(vararg v: Int) = ByteBuffer.allocate(v.size * 4).also { b -> v.forEach { b.putInt(it) } }.array()
    /** ftyp + big mdat + moov(chpl) so moov sits at the END, as in many non-faststart M4Bs. */
    private fun fileMoovLast(): ByteArray {
        val e = ByteArrayOutputStream()
        listOf(0L to "Intro", 90_500L to "Chapter 1").forEach { (ms, t) -> e.write(ByteBuffer.allocate(8).putLong(ms * 10_000).array()); e.write(t.length); e.write(t.toByteArray()) }
        val chpl = box("chpl", i32(0x01000000, 0), byteArrayOf(2), e.toByteArray())
        return box("ftyp", ByteArray(4)) + box("mdat", ByteArray(5000)) + box("moov", box("udta", chpl))
    }
    private class Fake(val have: MutableSet<Int>) : PieceSource {
        val asked = mutableListOf<Int>()
        override fun havePiece(piece: Int) = piece in have
        override fun prefetch(from: Int, count: Int) { for (i in 0 until count) asked += from + i }
    }

    @Test fun waitsForMoovAtEndThenReturnsChapters() {
        val bytes = fileMoovLast(); val f = File.createTempFile("m4b", ".m4b").apply { writeBytes(bytes) }
        val pl = 1000; val total = (bytes.size + pl - 1) / pl
        val fake = Fake(mutableSetOf(0))                                   // only the first piece has arrived
        val p = StreamChapterParser(f, 0, pl, bytes.size.toLong(), fake)
        assertNull(p.tryParse())                                           // needs a later piece
        assertTrue(fake.asked.isNotEmpty())
        fake.have.addAll(0 until total)                                    // download finishes
        assertEquals(listOf(Chapter(0, "Intro"), Chapter(90_500, "Chapter 1")), p.tryParse())
    }
    @Test fun neverReadsMissingPieces() {
        val bytes = fileMoovLast(); val f = File.createTempFile("m4b", ".m4b").apply { writeBytes(bytes) }
        val fake = Fake(mutableSetOf())
        assertNull(StreamChapterParser(f, 0, 1000, bytes.size.toLong(), fake).tryParse())
    }
    @Test fun awaitGivesUpWithEmpty() {
        val bytes = fileMoovLast(); val f = File.createTempFile("m4b", ".m4b").apply { writeBytes(bytes) }
        assertTrue(StreamChapterParser(f, 0, 1000, bytes.size.toLong(), Fake(mutableSetOf())).await(attempts = 3, sleep = {}).isEmpty())
    }
}
