package com.fitzy.torio.player

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.*
import com.fitzy.torio.TorioApp
import com.fitzy.torio.net.TorBoxApiClient
import com.fitzy.torio.net.isAudioFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File

/** Downloads every track of a book into app storage and flips the book to "downloaded". */
class DownloadWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    private fun foreground(text: String, pct: Int = -1): ForegroundInfo {
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW))
        val n = NotificationCompat.Builder(applicationContext, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Torio download").setContentText(if (pct >= 0) "$text · $pct%" else text).setOngoing(true).setOnlyAlertOnce(true)
            .apply { if (pct >= 0) setProgress(100, pct, false) else setProgress(100, 0, true) }.build()
        val id = (inputData.getString("bookId") ?: "").hashCode()
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(id, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else ForegroundInfo(id, n)
    }

    // Required for expedited work on Android 8-11; without it the worker crashes.
    override suspend fun getForegroundInfo() = foreground("Downloading audiobook")

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) { download() }

    private suspend fun download(): Result {
        val bookId = inputData.getString("bookId") ?: return Result.failure()
        val c = (applicationContext as TorioApp).container
        val dao = c.db.bookDao()
        val torbox = TorBoxApiClient(c.http) { c.settings.torboxKey }
        val dir = File(applicationContext.filesDir, "books/${bookId.hashCode()}").apply { mkdirs() }
        val title = dao.book(bookId)?.title ?: "audiobook"
        return try {
            val all = dao.tracks(bookId)
            for ((n, t) in all.withIndex()) {
                if (t.localPath != null && File(t.localPath).exists()) continue
                val label = "$title (${n + 1}/${all.size})"
                fun report(frac: Float) {
                    val pct = (((n + frac) / all.size) * 100).toInt().coerceIn(0, 100)
                    c.downloads.update { it + (bookId to pct) }   // several downloads run at once
                }
                report(0f)
                runCatching { setForeground(foreground(label, ((n.toFloat() / all.size) * 100).toInt())) }
                val tt = com.fitzy.torio.torrent.TorrentUri.parseTrack(t.remoteUrl)
                if (tt != null) {
                    c.torrent.ensureStarted(tt.hash, tt.magnet)
                    var lastFrac = -1f; var lastMove = System.currentTimeMillis()
                    while (!c.torrent.isFileComplete(tt.hash, tt.fileIndex)) {
                        val frac = c.torrent.fileProgress(tt.hash, tt.fileIndex)
                        if (frac != lastFrac) { lastFrac = frac; lastMove = System.currentTimeMillis() }
                        else if (System.currentTimeMillis() - lastMove > 10 * 60_000L) error("Torrent stalled (no progress for 10 min)")
                        report(frac)
                        runCatching { setForeground(foreground(label, (((n + frac) / all.size) * 100).toInt())) }
                        kotlinx.coroutines.delay(1000)
                    }
                    dao.setLocalPath(bookId, t.idx, c.torrent.layout(tt.hash, tt.fileIndex).file.absolutePath)
                    continue
                }
                val url = if (t.remoteUrl.startsWith("torbox://")) {
                    torbox.resolve(android.net.Uri.parse(t.remoteUrl))
                } else t.remoteUrl
                val ext = t.title.substringAfterLast('.', "").takeIf { isAudioFile("x.$it") } ?: "mp3"
                val out = File(dir, "${t.idx}.$ext")
                c.http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                    if (!r.isSuccessful) error("HTTP ${r.code}")
                    val total = r.body!!.contentLength()
                    var done = 0L; var lastPct = -1; var lastAt = 0L
                    r.body!!.byteStream().use { i -> out.outputStream().use { o ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            if (isStopped) throw kotlinx.coroutines.CancellationException("download cancelled")
                            val k = i.read(buf); if (k < 0) break
                            o.write(buf, 0, k); done += k
                            if (total > 0) {
                                val frac = done.toFloat() / total
                                report(frac)
                                val pct = (((n + frac) / all.size) * 100).toInt()
                                val now = System.currentTimeMillis()
                                if (pct != lastPct && now - lastAt > 1000) {
                                    lastPct = pct; lastAt = now
                                    runCatching { setForeground(foreground(label, pct)) }
                                }
                            }
                        }
                    } }
                }
                dao.setLocalPath(bookId, t.idx, out.absolutePath)
            }
            dao.setDownloaded(bookId, true)
            Result.success()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            timber.log.Timber.tag("Download").e(e, "download failed, attempt $runAttemptCount")
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        } finally {
            c.downloads.update { it - bookId }
        }
    }

    companion object {
        private const val CHANNEL = "downloads"
        fun cancel(ctx: Context, bookId: String) { WorkManager.getInstance(ctx).cancelUniqueWork("dl-$bookId") }
        fun enqueue(ctx: Context, bookId: String) {
            val req = OneTimeWorkRequestBuilder<DownloadWorker>()
                .setInputData(workDataOf("bookId" to bookId))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST).build()
            WorkManager.getInstance(ctx).enqueueUniqueWork("dl-$bookId", ExistingWorkPolicy.KEEP, req)
        }
    }
}
