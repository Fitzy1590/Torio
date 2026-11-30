package com.fitzy.torio

import com.fitzy.torio.diagnostics.Redactor
import org.junit.Assert.*
import org.junit.Test

class RedactorTest {
    @Test fun removesExactSecrets() = assertFalse(Redactor.redact("key abc123SECRET used", listOf("abc123SECRET")).contains("abc123SECRET"))
    @Test fun bearerAndTokenParams() {
        val r = Redactor.redact("Authorization: Bearer eyJhbGci.x.y and https://h/api?token=zzz999&a=1")
        assertFalse(r.contains("eyJhbGci")); assertFalse(r.contains("zzz999")); assertTrue(r.contains("a=1"))
    }
    @Test fun magnetHashAndTrackersAndPaths() {
        val r = Redactor.redact("magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567&tr=http://t/announce?pk=SECRET file /data/user/0/com.fitzy.torio/files/Audiobooks/x.m4b")
        assertFalse(r.contains("0123456789abcdef")); assertFalse(r.contains("pk=SECRET")); assertFalse(r.contains("/data/user/0"))
    }
    @Test fun leavesPlainTextAlone() = assertEquals("Playing track 3 at 12000 ms", Redactor.redact("Playing track 3 at 12000 ms"))
}
