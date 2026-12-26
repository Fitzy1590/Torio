package com.fitzy.torio.audio

import java.io.RandomAccessFile

data class Chapter(val startMs: Long, val title: String)

interface ByteSource {
    val size: Long
    fun read(offset: Long, length: Int): ByteArray
}

class ByteArraySource(private val data: ByteArray) : ByteSource {
    override val size get() = data.size.toLong()
    override fun read(offset: Long, length: Int): ByteArray {
        val s = offset.toInt().coerceIn(0, data.size)
        return data.copyOfRange(s, (s + length).coerceAtMost(data.size))
    }
}

class FileSource(private val f: RandomAccessFile) : ByteSource {
    override val size get() = f.length()
    override fun read(offset: Long, length: Int): ByteArray {
        val n = minOf(length.toLong(), (size - offset).coerceAtLeast(0)).toInt()
        return ByteArray(n).also { f.seek(offset); f.readFully(it) }
    }
}

/** Pure-Kotlin MP4/M4B chapter reader (Nero `chpl`, then QuickTime text-track via `stbl`) and folder/CUE timelines. */
object M4bChapterParser {
    private const val MAX_SAMPLES = 100_000
    private class Atom(val type: String, val bodyStart: Int, val end: Int)

    /** Returns chapters sorted by start, or empty if the file has none. */
    fun parse(src: ByteSource): List<Chapter> {
        val moov = readMoov(src) ?: return emptyList()
        val top = atoms(moov, 0, moov.size).firstOrNull { it.type == "moov" } ?: return emptyList()
        val kids = atoms(moov, top.bodyStart, top.end)
        kids.firstOrNull { it.type == "udta" }?.let { udta ->
            atoms(moov, udta.bodyStart, udta.end).firstOrNull { it.type == "chpl" }?.let { c ->
                val r = parseChpl(moov, c)
                if (r.isNotEmpty()) return r
            }
        }
        for (trak in kids.filter { it.type == "trak" }) {
            val r = parseTextTrack(moov, trak, src)
            if (r.isNotEmpty()) return r
        }
        return emptyList()
    }

    private fun readMoov(src: ByteSource): ByteArray? {
        var p = 0L
        while (p + 8 <= src.size) {
            val h = src.read(p, 16)
            if (h.size < 8) return null
            var size = u32(h, 0); var hdr = 8
            if (size == 1L && h.size >= 16) { size = u64(h, 8); hdr = 16 } else if (size == 0L) size = src.size - p
            if (size < hdr) return null
            if (String(h, 4, 4, Charsets.ISO_8859_1) == "moov") {
                if (size > 64L * 1024 * 1024) return null
                return src.read(p, size.toInt())
            }
            p += size
        }
        return null
    }

    private fun parseChpl(b: ByteArray, a: Atom): List<Chapter> {
        var p = a.bodyStart
        val version = b[p].toInt(); p += 4
        if (version == 1) p += 4
        val n = b[p++].toInt() and 0xFF
        val out = ArrayList<Chapter>(n)
        repeat(n) {
            if (p + 9 > a.end) return out
            val start = u64(b, p) / 10_000; p += 8
            val len = b[p++].toInt() and 0xFF
            if (p + len > a.end) return out
            out += Chapter(start, String(b, p, len, Charsets.UTF_8)); p += len
        }
        return out.sortedBy { it.startMs }
    }

    private fun parseTextTrack(b: ByteArray, trak: Atom, src: ByteSource): List<Chapter> {
        val mdia = child(b, trak, "mdia") ?: return emptyList()
        val hdlr = child(b, mdia, "hdlr") ?: return emptyList()
        if (String(b, hdlr.bodyStart + 8, 4, Charsets.ISO_8859_1) != "text") return emptyList()
        val mdhd = child(b, mdia, "mdhd") ?: return emptyList()
        val timescale = u32(b, mdhd.bodyStart + if (b[mdhd.bodyStart].toInt() == 1) 20 else 12)
        val stbl = child(b, child(b, mdia, "minf") ?: return emptyList(), "stbl") ?: return emptyList()
        val stts = child(b, stbl, "stts"); val stsz = child(b, stbl, "stsz"); val stsc = child(b, stbl, "stsc")
        val stco = child(b, stbl, "stco"); val co64 = child(b, stbl, "co64")
        if (timescale <= 0 || stts == null || stsz == null || stsc == null || (stco == null && co64 == null)) return emptyList()

        val sizes = run {
            val fixed = u32(b, stsz.bodyStart + 4).toInt(); val n = u32(b, stsz.bodyStart + 8).toInt()
            if (n !in 0..MAX_SAMPLES) return emptyList()   // a damaged file must not allocate gigabytes
            IntArray(n) { if (fixed != 0) fixed else u32(b, stsz.bodyStart + 12 + it * 4).toInt() }
        }
        val chunkOffsets = if (stco != null) {
            val n = u32(b, stco.bodyStart + 4).toInt(); LongArray(n) { u32(b, stco.bodyStart + 8 + it * 4) }
        } else {
            val n = u32(b, co64!!.bodyStart + 4).toInt(); LongArray(n) { u64(b, co64.bodyStart + 8 + it * 8) }
        }
        val sc = u32(b, stsc.bodyStart + 4).toInt()
        val firstChunk = IntArray(sc) { u32(b, stsc.bodyStart + 8 + it * 12).toInt() }
        val perChunk = IntArray(sc) { u32(b, stsc.bodyStart + 12 + it * 12).toInt() }

        val chapters = ArrayList<Chapter>()
        var sample = 0; var startTicks = 0L
        val deltas = ArrayList<Long>()
        repeat(u32(b, stts.bodyStart + 4).toInt()) { e ->
            val cnt = u32(b, stts.bodyStart + 8 + e * 8).toInt(); val d = u32(b, stts.bodyStart + 12 + e * 8)
            if (cnt !in 0..MAX_SAMPLES - deltas.size) return emptyList()
            repeat(cnt) { deltas += d }
        }
        for (c in chunkOffsets.indices) {
            val i = (sc - 1 downTo 0).first { firstChunk[it] <= c + 1 }
            var off = chunkOffsets[c]
            repeat(perChunk[i]) {
                if (sample >= sizes.size) return chapters
                val raw = src.read(off, sizes[sample])
                if (raw.size >= 2) {
                    val len = ((raw[0].toInt() and 0xFF) shl 8 or (raw[1].toInt() and 0xFF)).coerceAtMost(raw.size - 2)
                    chapters += Chapter(startTicks * 1000 / timescale, String(raw, 2, len, Charsets.UTF_8))
                }
                off += sizes[sample]
                startTicks += deltas.getOrElse(sample) { 0 }
                sample++
            }
        }
        return chapters
    }

    /** One chapter per file on a single continuous timeline. */
    fun folderChapters(tracks: List<Pair<String, Long>>): List<Chapter> {
        var t = 0L
        return tracks.map { (title, dur) -> Chapter(t, title).also { t += dur } }
    }

    /**
     * CUE sheet: INDEX 01 mm:ss:ff (75 frames/s). With several FILE entries, each INDEX is relative to its file,
     * so [fileDurationsMs] (same order as the FILE lines) shifts it onto the whole-book timeline.
     */
    fun parseCue(text: String, fileDurationsMs: List<Long> = emptyList()): List<Chapter> {
        val out = ArrayList<Chapter>()
        var fileIdx = -1; var title: String? = null; var trackNo = 0
        for (line in text.lines().map { it.trim() }) {
            when {
                line.startsWith("FILE ", true) -> fileIdx++
                line.startsWith("TRACK ", true) -> { trackNo++; title = null }
                line.startsWith("TITLE ", true) && trackNo > 0 -> title = line.substring(6).trim().removeSurrounding("\"")
                line.startsWith("INDEX 01 ", true) -> {
                    val p = line.substring(9).trim().split(":").mapNotNull { it.toLongOrNull() }
                    if (p.size == 3) {
                        val base = fileDurationsMs.take(fileIdx.coerceAtLeast(0)).sum()
                        out += Chapter(base + (p[0] * 60 + p[1]) * 1000 + p[2] * 1000 / 75, title ?: "Track $trackNo")
                    }
                }
            }
        }
        return out.sortedBy { it.startMs }
    }

    /** Index of the chapter containing [posMs], or -1 if there are none. */
    fun indexAt(chapters: List<Chapter>, posMs: Long): Int =
        chapters.indexOfLast { it.startMs <= posMs }.let { if (it < 0 && chapters.isNotEmpty()) 0 else it }

    private fun child(b: ByteArray, parent: Atom, type: String) = atoms(b, parent.bodyStart, parent.end).firstOrNull { it.type == type }

    private fun atoms(b: ByteArray, from: Int, to: Int): List<Atom> {
        val out = ArrayList<Atom>(); var p = from
        while (p + 8 <= to) {
            var size = u32(b, p); var hdr = 8
            if (size == 1L) { size = u64(b, p + 8); hdr = 16 } else if (size == 0L) size = (to - p).toLong()
            if (size < hdr || size > to - p) break   // not p + size: a huge 64-bit size overflows
            out += Atom(String(b, p + 4, 4, Charsets.ISO_8859_1), p + hdr, (p + size).toInt()); p += size.toInt()
        }
        return out
    }

    private fun u32(b: ByteArray, o: Int): Long =
        ((b[o].toLong() and 0xFF) shl 24) or ((b[o + 1].toLong() and 0xFF) shl 16) or ((b[o + 2].toLong() and 0xFF) shl 8) or (b[o + 3].toLong() and 0xFF)

    private fun u64(b: ByteArray, o: Int): Long = (u32(b, o) shl 32) or u32(b, o + 4)
}
