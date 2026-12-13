package com.fitzy.torio.diagnostics

import android.app.ActivityManager
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import com.fitzy.torio.AppContainer
import com.fitzy.torio.audio.dsp.PureVoiceState
import java.io.File
import java.text.SimpleDateFormat
import java.util.*
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Builds `torio-diagnostics-<timestamp>.zip` in the external cache. Every text part goes through [Redactor]. */
object DiagnosticExporter {
    fun export(ctx: Context, c: AppContainer): File {
        val secrets = listOf(c.settings.torboxKey, c.settings.absToken).filter { it.isNotBlank() }
        val dir = File(ctx.externalCacheDir ?: ctx.cacheDir, "diagnostics").also { it.mkdirs(); it.listFiles()?.forEach { f -> f.delete() } }
        val out = File(dir, "torio-diagnostics-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())}.zip")
        val parts = linkedMapOf(
            "device.txt" to device(ctx),
            "log.txt" to (if (Diag.enabled) Diag.snapshot().joinToString("\n").ifEmpty { "(log is on but empty)" } else "(logging is OFF; turn it on in Settings and reproduce the problem)"),
            "audio.txt" to audio(c),
            "stream.txt" to "torrent engine: ${c.torrent.stats()}\nin-process data source (no listening port)",
            "database.txt" to database(c),
        )
        ZipOutputStream(out.outputStream().buffered()).use { z ->
            for ((n, t) in parts) { z.putNextEntry(ZipEntry(n)); z.write(Redactor.redact(t, secrets).toByteArray()); z.closeEntry() }
        }
        return out
    }

    private fun device(ctx: Context): String {
        val mi = ActivityManager.MemoryInfo().also { ctx.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        val outs = ctx.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS).joinToString { typeName(it.type) }
        return """Android SDK ${Build.VERSION.SDK_INT} (${Build.VERSION.RELEASE})
Device ${Build.MANUFACTURER} ${Build.MODEL}
CPU ABIs ${Build.SUPPORTED_ABIS.joinToString()}
RAM total ${mi.totalMem shr 20} MB, available ${mi.availMem shr 20} MB, low=${mi.lowMemory}
Audio outputs: $outs
Output profile: ${PureVoiceState.profile}
Bluetooth codec: not readable by apps"""
    }

    private fun typeName(t: Int) = when (t) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "speaker"; AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "bluetooth-a2dp"
        AudioDeviceInfo.TYPE_BLE_HEADSET -> "ble-headset"; AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "bluetooth-sco"
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "wired"; else -> "type$t"
    }

    private fun audio(c: AppContainer): String = """Studio voice chain setting: ${c.settings.studioDsp}
Neural voice isolation setting: ${c.settings.neuralIsolate}
Pure Voice: ${PureVoiceState.enabled.value}, exciter: ${PureVoiceState.exciter}
Pipeline status: ${PureVoiceState.status.value}
Float DSP badge: ${PureVoiceState.badge.value ?: "not active"}
Loudness levelling: ${PureVoiceState.leveling}
Isolator: ${PureVoiceState.isolatorProbe?.invoke() ?: "not running"}
AudioTrack buffer: configured minimum ${if (PureVoiceState.profile == com.fitzy.torio.audio.dsp.OutputProfile.EARBUD) 400 else 250} ms (live underrun counts are not collected)"""

    private fun database(c: AppContainer): String = runCatching {
        val h = c.db.openHelper.readableDatabase
        val ic = h.query("PRAGMA integrity_check").use { if (it.moveToFirst()) it.getString(0) else "no result" }
        val enc = runCatching { File(h.path!!).let { f -> if (com.fitzy.torio.data.DbCipher.isPlain(f)) "PLAIN" else "encrypted" } }.getOrDefault("unknown")
        "integrity_check: $ic\nfile: $enc"
    }.getOrElse { "integrity_check failed: ${it.javaClass.simpleName}" }
}
