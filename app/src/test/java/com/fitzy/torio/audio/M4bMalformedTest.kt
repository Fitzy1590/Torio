package com.fitzy.torio.audio

import java.nio.ByteBuffer
import org.junit.Assert.assertTrue
import org.junit.Test

class M4bMalformedTest {
    /** A 64-bit atom size near Long.MAX used to overflow the bounds check and crash the parser. */
    @Test fun hugeAtomSizeIsIgnored() {
        val bad = ByteBuffer.allocate(16).putInt(1).put("udta".toByteArray()).putLong(Long.MAX_VALUE).array()
        val moov = ByteBuffer.allocate(8 + bad.size).putInt(8 + bad.size).put("moov".toByteArray()).put(bad).array()
        assertTrue(M4bChapterParser.parse(ByteArraySource(moov)).isEmpty())
    }
}
