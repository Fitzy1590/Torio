package com.fitzy.torio.audio

import com.fitzy.torio.audio.seek.UndoJumpController
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class AudioEngineTest {
    private fun box(type: String, vararg body: ByteArray): ByteArray {
        val n = body.sumOf { it.size }
        return ByteBuffer.allocate(8 + n).putInt(8 + n).put(type.toByteArray(Charsets.ISO_8859_1)).also { b -> body.forEach { b.put(it) } }.array()
    }
    private fun i32(vararg v: Int) = ByteBuffer.allocate(v.size * 4).also { b -> v.forEach { b.putInt(it) } }.array()

    @Test fun chplChapters() {
        val e = ByteArrayOutputStream()
        listOf(0L to "Intro", 90_500L to "Chapter 1").forEach { (ms, t) ->
            e.write(ByteBuffer.allocate(8).putLong(ms * 10_000).array()); e.write(t.length); e.write(t.toByteArray())
        }
        val chpl = box("chpl", i32(0x01000000, 0), byteArrayOf(2), e.toByteArray())
        val file = box("ftyp", ByteArray(4)) + box("moov", box("udta", chpl))
        val ch = M4bChapterParser.parse(ByteArraySource(file))
        assertEquals(listOf(Chapter(0, "Intro"), Chapter(90_500, "Chapter 1")), ch)
    }

    @Test fun stblTextTrackChapters() {
        fun sample(t: String) = byteArrayOf(0, t.length.toByte()) + t.toByteArray()
        val s1 = sample("One"); val s2 = sample("Two")
        val ftyp = box("ftyp", ByteArray(4))
        val mdatStart = ftyp.size + 8
        val mdat = box("mdat", s1, s2)
        val stbl = box("stbl",
            box("stts", i32(0, 2, 1, 3000, 1, 6000)),
            box("stsz", i32(0, 0, 2, s1.size, s2.size)),
            box("stsc", i32(0, 1, 1, 2, 1)),
            box("stco", i32(0, 1, mdatStart)))
        val mdhd = box("mdhd", i32(0, 0, 0, 1000, 0))
        val hdlr = box("hdlr", i32(0, 0), "text".toByteArray(), ByteArray(12))
        val trak = box("trak", box("mdia", mdhd, hdlr, box("minf", stbl)))
        val ch = M4bChapterParser.parse(ByteArraySource(ftyp + mdat + box("moov", trak)))
        assertEquals(listOf(Chapter(0, "One"), Chapter(3000, "Two")), ch)
    }

    @Test fun noChaptersIsEmpty() {
        assertTrue(M4bChapterParser.parse(ByteArraySource(box("ftyp", ByteArray(4)) + box("moov", box("udta")))).isEmpty())
    }

    @Test fun folderTimelineAndIndex() {
        val ch = M4bChapterParser.folderChapters(listOf("a" to 1000L, "b" to 2000L, "c" to 500L))
        assertEquals(listOf(0L, 1000L, 3000L), ch.map { it.startMs })
        assertEquals(1, M4bChapterParser.indexAt(ch, 2999))
        assertEquals(2, M4bChapterParser.indexAt(ch, 3000))
    }

    @Test fun cueSingleAndMultiFile() {
        val cue = "FILE \"a.mp3\" MP3\n TRACK 01 AUDIO\n  TITLE \"Intro\"\n  INDEX 01 00:00:00\n TRACK 02 AUDIO\n  TITLE \"Part\"\n  INDEX 01 01:30:37\n"
        assertEquals(listOf(Chapter(0, "Intro"), Chapter(90_000 + 37 * 1000 / 75, "Part")), M4bChapterParser.parseCue(cue))
        val multi = "FILE \"a\" MP3\n TRACK 01 AUDIO\n  INDEX 01 00:00:00\nFILE \"b\" MP3\n TRACK 02 AUDIO\n  INDEX 01 00:00:00\n"
        assertEquals(listOf(0L, 60_000L), M4bChapterParser.parseCue(multi, listOf(60_000L, 5_000L)).map { it.startMs })
    }

    @Test fun undoJump() {
        val u = UndoJumpController()
        assertFalse(u.onSeek(1000, 3000)); assertFalse(u.canUndo)
        assertTrue(u.onSeek(10_000, 60_000)); assertTrue(u.onSeek(60_000, 5_000))
        assertEquals(60_000L, u.undo()); assertEquals(10_000L, u.undo()); assertNull(u.undo())
    }

    @Test fun undoStackCappedAt50() {
        val u = UndoJumpController()
        repeat(60) { u.onSeek(it * 10_000L, it * 10_000L + 6_000) }
        assertEquals(50, u.size)
        repeat(49) { u.undo() }
        assertEquals(100_000L, u.undo()) // oldest kept = jump #10
    }

    @Test fun autoRewindScales() {
        assertEquals(2_000L, AutoRewind.rewindMs(5_000))
        assertEquals(10_000L, AutoRewind.rewindMs(10 * 60_000L))
        assertEquals(20_000L, AutoRewind.rewindMs(5 * 3_600_000L))
        assertEquals(30_000L, AutoRewind.rewindMs(13 * 3_600_000L))
        assertEquals(0L, AutoRewind.resumePosition(1_000, 99_999_999, 0))
        assertEquals(50_000L, AutoRewind.resumePosition(55_000, 5_000 * 60L, 50_000)) // stays in chapter
        assertEquals(41_000L, AutoRewind.resumePosition(51_000, 5_000 * 60L, 50_000)) // 1s into chapter -> may cross
    }
}

class SleepTimerTest {
    @org.junit.Test fun fadeAndReset() {
        val t = com.fitzy.torio.audio.dsp.SleepTimer(10 * 60_000, 60_000, 600_000)
        org.junit.Assert.assertEquals(1f, t.gain(500_000), 0f)
        org.junit.Assert.assertEquals(0.5f, t.gain(570_000), 0.001f)
        org.junit.Assert.assertTrue(t.done(600_000))
        t.reset(580_000)
        org.junit.Assert.assertFalse(t.done(600_000)); org.junit.Assert.assertEquals(1f, t.gain(600_000), 0f)
    }
    @org.junit.Test fun shakeDebounced() {
        val s = com.fitzy.torio.audio.dsp.ShakeDetector()
        org.junit.Assert.assertFalse(s.onSample(0f, 0f, 9.8f, 0))
        org.junit.Assert.assertTrue(s.onSample(12f, 10f, 5f, 100))
        org.junit.Assert.assertFalse(s.onSample(12f, 10f, 5f, 600))
        org.junit.Assert.assertTrue(s.onSample(12f, 10f, 5f, 1200))
    }
}

class AbsMergeTest {
    private val m = com.fitzy.torio.sync.AbsMerge
    @org.junit.Test fun locate() {
        org.junit.Assert.assertEquals(1 to 500L, m.locate(listOf(1000L, 2000L), 1500))
        org.junit.Assert.assertEquals(1 to 2000L, m.locate(listOf(1000L, 2000L), 9999))
        org.junit.Assert.assertNull(m.locate(listOf(1000L, 0L), 1500))
    }
    @org.junit.Test fun newestWinsTieFurthest() {
        org.junit.Assert.assertTrue(m.remoteWins(1, 500, 2, 100))
        org.junit.Assert.assertFalse(m.remoteWins(2, 100, 1, 500))
        org.junit.Assert.assertTrue(m.remoteWins(2, 100, 2, 500))
        org.junit.Assert.assertFalse(m.remoteWins(2, 500, 2, 100))
    }
}
