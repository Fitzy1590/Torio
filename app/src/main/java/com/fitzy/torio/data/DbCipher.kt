package com.fitzy.torio.data

import android.content.Context
import android.util.Log
import androidx.room.Room
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import net.zetetic.database.sqlcipher.SQLiteDatabase
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import java.io.File
import java.security.SecureRandom

/** Opens `torio.db` encrypted with SQLCipher; migrates an old plain file once. On any failure the plain DB keeps working. */
object DbCipher {
    private const val NAME = "torio.db"
    private val TABLES = listOf("books", "tracks", "progress")

    /** 32 random bytes as hex, kept in EncryptedSharedPreferences (Android Keystore master key). Used as the SQLCipher passphrase. */
    private fun passphrase(ctx: Context): String {
        val sp = EncryptedSharedPreferences.create(ctx, "torio_secure", MasterKey.Builder(ctx).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV, EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
        sp.getString("db_key", null)?.let { return it }
        val k = ByteArray(32).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        sp.edit().putString("db_key", k).commit()
        return k
    }

    fun open(ctx: Context): TorioDatabase {
        val plain = { Room.databaseBuilder(ctx, TorioDatabase::class.java, fallbackName(ctx.getDatabasePath(NAME))).build() }
        return try {
            System.loadLibrary("sqlcipher")
            val key = passphrase(ctx)
            recover(ctx.getDatabasePath(NAME))
            val f = ctx.getDatabasePath(NAME)
            if (f.exists() && isPlain(f)) migrate(ctx, f, key)
            Room.databaseBuilder(ctx, TorioDatabase::class.java, NAME).openHelperFactory(SupportOpenHelperFactory(key.toByteArray())).build()
        } catch (t: Throwable) {
            Log.e("Torio", "Encrypted database unavailable, using plain: ${t.javaClass.simpleName}")   // never log the key
            plain()
        }
    }

    /** Never open an encrypted file without its key: Android's corruption handler would delete it. */
    fun fallbackName(f: File): String = if (f.length() > 0 && !runCatching { isPlain(f) }.getOrDefault(false)) "torio-fallback.db" else NAME

    /** A plain SQLite file starts with this 16-byte header; an encrypted one looks random. */
    fun isPlain(f: File): Boolean = f.inputStream().use { s -> ByteArray(16).also { s.read(it) } }.contentEquals("SQLite format 3\u0000".toByteArray(Charsets.ISO_8859_1))

    /** Crash between the rename steps: plain was moved aside but the encrypted file never took its place. */
    fun recover(f: File) {
        val old = File(f.path + ".old")
        if (!old.exists()) return
        if (f.exists()) old.delete() else old.renameTo(f)
    }

    private fun migrate(ctx: Context, plainFile: File, key: String) {
        val enc = File(plainFile.path + ".enc").also { it.delete() }
        val db = SQLiteDatabase.openDatabase(plainFile.path, "", null, SQLiteDatabase.OPEN_READWRITE, null)
        val want = try {
            db.rawExecSQL("PRAGMA wal_checkpoint(TRUNCATE)")
            val ver = db.rawQuery("PRAGMA user_version", emptyArray<Any>()).use { it.moveToFirst(); it.getInt(0) }
            db.rawExecSQL("ATTACH DATABASE '${enc.path.replace("'", "''")}' AS encrypted KEY '$key'")
            db.rawExecSQL("SELECT sqlcipher_export('encrypted')")
            db.rawExecSQL("PRAGMA encrypted.user_version = $ver")
            db.rawExecSQL("DETACH DATABASE encrypted")
            TABLES.associateWith { t -> db.rawQuery("SELECT COUNT(*) FROM $t", emptyArray<Any>()).use { it.moveToFirst(); it.getLong(0) } }
        } finally { db.close() }
        val check = SQLiteDatabase.openDatabase(enc.path, key, null, SQLiteDatabase.OPEN_READONLY, null)
        val got = try { TABLES.associateWith { t -> check.rawQuery("SELECT COUNT(*) FROM $t", emptyArray<Any>()).use { it.moveToFirst(); it.getLong(0) } } } finally { check.close() }
        if (got != want) { enc.delete(); error("row counts differ $want vs $got") }
        val old = File(plainFile.path + ".old")
        check(plainFile.renameTo(old)) { "rename failed" }
        if (!enc.renameTo(plainFile)) { old.renameTo(plainFile); error("rename failed") }
        old.delete(); File(plainFile.path + "-wal").delete(); File(plainFile.path + "-shm").delete()
    }
}
