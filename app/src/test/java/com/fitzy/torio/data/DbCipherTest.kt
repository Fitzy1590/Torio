package com.fitzy.torio.data

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class DbCipherTest {
    private fun tmp() = File.createTempFile("torio", ".db")
    @Test fun plainHeaderDetected() { val f = tmp(); f.writeBytes("SQLite format 3\u0000".toByteArray(Charsets.ISO_8859_1) + ByteArray(100)); assertTrue(DbCipher.isPlain(f)) }
    @Test fun encryptedFileIsNotPlain() { val f = tmp(); f.writeBytes(ByteArray(200) { (it * 31 + 7).toByte() }); assertFalse(DbCipher.isPlain(f)) }
    @Test fun recoverRestoresPlainWhenEncryptedNeverArrived() {
        val f = tmp(); f.delete(); val old = File(f.path + ".old"); old.writeText("data")
        DbCipher.recover(f); assertTrue(f.exists()); assertFalse(old.exists()); assertEquals("data", f.readText())
    }
    @Test fun recoverDropsLeftoverWhenEncryptedPresent() {
        val f = tmp(); f.writeText("enc"); val old = File(f.path + ".old"); old.writeText("plain")
        DbCipher.recover(f); assertEquals("enc", f.readText()); assertFalse(old.exists())
    }

    @Test fun fallbackNeverReusesAnEncryptedFile() {
        val f = java.io.File.createTempFile("torio", ".db")
        try {
            assertEquals("torio.db", DbCipher.fallbackName(f))   // empty
            f.writeBytes(ByteArray(64) { 7 })
            assertEquals("torio-fallback.db", DbCipher.fallbackName(f))
            f.writeBytes("SQLite format 3\u0000 rest".toByteArray())
            assertEquals("torio.db", DbCipher.fallbackName(f))
        } finally { f.delete() }
    }
}
