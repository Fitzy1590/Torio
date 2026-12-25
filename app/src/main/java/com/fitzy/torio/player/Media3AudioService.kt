package com.fitzy.torio.player

import android.content.Intent
import android.net.Uri
import androidx.media3.common.*
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.fitzy.torio.TorioApp
import com.fitzy.torio.audio.AutoRewind
import com.fitzy.torio.audio.dsp.ShakeDetector
import com.fitzy.torio.audio.dsp.SleepTimer
import com.fitzy.torio.data.ProgressEntity
import com.fitzy.torio.net.TorBoxApiClient
import kotlinx.coroutines.*

/**
 * Owns the only ExoPlayer. Streams use big RAM buffers (read-ahead across chapters), `torbox://` URIs are
 * resolved to fresh CDN links just before they're read, and progress is written to Room every 3 s.
 */
class Media3AudioService : MediaSessionService() {
    private var session: MediaSession? = null
    private lateinit var player: ExoPlayer
    private val dsp = VoiceDspEnhancer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var saver: Job? = null
    private var pausedAt = 0L
    private var btOptimizer: com.fitzy.torio.audio.bluetooth.BluetoothAudioOptimizer? = null
    private var sleep: SleepTimer? = null
    private var sleepJob: Job? = null
    private val shake = ShakeDetector()
    private val shakeListener = object : android.hardware.SensorEventListener {
        override fun onSensorChanged(e: android.hardware.SensorEvent) {
            val now = System.currentTimeMillis()
            if (shake.onSample(e.values[0], e.values[1], e.values[2], now)) { sleep?.reset(now); player.volume = 1f }
        }
        override fun onAccuracyChanged(s: android.hardware.Sensor?, a: Int) {}
    }

    private fun setSleep(minutes: Int) {
        sleepJob?.cancel()
        val sm = getSystemService(android.hardware.SensorManager::class.java)
        sm.unregisterListener(shakeListener); player.volume = 1f
        session?.setSessionExtras(android.os.Bundle())
        if (minutes <= 0) { sleep = null; return }
        val dur = minutes * 60_000L
        val t = SleepTimer(dur, deadlineMs = System.currentTimeMillis() + dur); sleep = t
        sm.getDefaultSensor(android.hardware.Sensor.TYPE_ACCELEROMETER)?.let { sm.registerListener(shakeListener, it, android.hardware.SensorManager.SENSOR_DELAY_UI) }
        sleepJob = scope.launch {
            while (isActive) {
                val now = System.currentTimeMillis()
                if (t.done(now)) { player.pause(); player.volume = 1f; sm.unregisterListener(shakeListener); sleep = null; session?.setSessionExtras(android.os.Bundle()); break }
                player.volume = t.gain(now)
                session?.setSessionExtras(android.os.Bundle().apply { putLong("sleepLeft", t.remainingMs(now)) })
                delay(500)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        val c = (application as TorioApp).container
        val torbox = TorBoxApiClient(c.http) { c.settings.torboxKey }

        val http = OkHttpDataSource.Factory(c.http)
        val resolving = ResolvingDataSource.Factory(http) { spec: DataSpec ->
            if (spec.uri.scheme == "torbox") {
                // Loader only handles IOException as a normal load error.
                val link = try { torbox.resolve(spec.uri) } catch (e: java.io.IOException) { throw e } catch (e: Exception) { throw java.io.IOException(e.message, e) }
                spec.withUri(Uri.parse(link))
            } else spec
        }
        val load = DefaultLoadControl.Builder()
            .setAllocator(androidx.media3.exoplayer.upstream.DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE))
            .setBufferDurationsMs(60_000, 600_000, 1_500, 4_000)   // keep 10 min ahead, start in 1.5 s
            .setTargetBufferBytes(96 * 1024 * 1024)
            .setPrioritizeTimeOverSizeThresholds(false)
            .setBackBuffer(60_000, true)
            .build()

        com.fitzy.torio.audio.dsp.PureVoiceState.enabled.value = c.settings.pureVoice
        com.fitzy.torio.audio.dsp.PureVoiceState.exciter = c.settings.exciter
        com.fitzy.torio.audio.dsp.PureVoiceState.leveling = c.settings.levelLoudness
        btOptimizer = com.fitzy.torio.audio.bluetooth.BluetoothAudioOptimizer(this).also { it.start() }
        val studio = c.settings.studioDsp; val neural = c.settings.neuralIsolate; val floatPath = studio || neural
        com.fitzy.torio.audio.dsp.PureVoiceState.status.value = if (floatPath) "Waiting for playback" else "Off in Settings"
        val renderers = object : androidx.media3.exoplayer.DefaultRenderersFactory(this) {
            override fun buildAudioSink(context: android.content.Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean) =
                if (!floatPath) super.buildAudioSink(context, enableFloatOutput, enableAudioTrackPlaybackParams)
                // 16-bit sink on purpose: Media3 1.5.1 drops custom processors (and Sonic speed, silence skipping) in float output mode.
                // The float DSP runs between ToFloatProcessor and ToInt16DitherProcessor instead.
                else androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    // Earbuds/Bluetooth: bigger AudioTrack buffer (min 400 ms vs 250 ms default) against underruns on a lossy link. Unmeasured.
                    .setAudioTrackBufferSizeProvider(androidx.media3.exoplayer.audio.DefaultAudioTrackBufferSizeProvider.Builder()
                        .setMinPcmBufferDurationUs(if (com.fitzy.torio.audio.dsp.PureVoiceState.profile == com.fitzy.torio.audio.dsp.OutputProfile.EARBUD) 400_000 else 250_000).build())
                    .setAudioProcessors(listOfNotNull(
                        com.fitzy.torio.audio.dsp.ToFloatProcessor(),
                        com.fitzy.torio.audio.dsp.Resample48kProcessor(),
                        if (neural) com.fitzy.torio.audio.dsp.NeuralVoiceIsolatorProcessor(applicationContext) else null,
                        if (studio) com.fitzy.torio.audio.dsp.StudioAudioDSPChain() else null,
                        com.fitzy.torio.audio.dsp.ToInt16DitherProcessor(),
                    ).toTypedArray()).build()
        }
        player = ExoPlayer.Builder(this, renderers)
            .setMediaSourceFactory(DefaultMediaSourceFactory(DataSource.Factory { com.fitzy.torio.torrent.RoutingDataSource(resolving.createDataSource(), com.fitzy.torio.torrent.TorrentDataSource(c.torrent)) }))
            .setLoadControl(load)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        player.skipSilenceEnabled = c.settings.skipSilence
        dsp.isolateOn = c.settings.voiceIsolate
        player.setPlaybackParameters(PlaybackParameters(c.settings.speed, 1f))  // pitch stays 1 = pitch-preserved
        session = MediaSession.Builder(this, player).setCallback(object : MediaSession.Callback {
            override fun onConnect(s: MediaSession, ctl: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
                val cmds = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().apply {
                    // The service is exported for headsets and system controls; only Torio gets its private commands.
                    if (ctl.packageName == packageName) add(PlayerConnection.DSP_CMD).add(PlayerConnection.ISOLATE_CMD).add(PlayerConnection.SILENCE_CMD).add(PlayerConnection.SLEEP_CMD)
                }.build()
                return MediaSession.ConnectionResult.accept(cmds, MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS)
            }
            override fun onCustomCommand(s: MediaSession, ctl: MediaSession.ControllerInfo, cmd: androidx.media3.session.SessionCommand, args: android.os.Bundle):
                com.google.common.util.concurrent.ListenableFuture<androidx.media3.session.SessionResult> {
                if (cmd.customAction == "torio.dsp") dsp.setEnabled(args.getBoolean("on", true))
                if (cmd.customAction == "torio.isolate") dsp.setIsolate(args.getBoolean("on", false))
                if (cmd.customAction == "torio.sleep") setSleep(args.getInt("min", 0))
                if (cmd.customAction == "torio.silence") { timber.log.Timber.tag("Player").i("silence cmd on=${args.getBoolean("on", false)} pos=${player.currentPosition}"); player.skipSilenceEnabled = args.getBoolean("on", false) }
                return com.google.common.util.concurrent.Futures.immediateFuture(androidx.media3.session.SessionResult(androidx.media3.session.SessionResult.RESULT_SUCCESS))
            }
        }).build()

        player.addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
            override fun onAudioUnderrun(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, bufferSize: Int, bufferSizeMs: Long, elapsedSinceLastFeedMs: Long) {
                timber.log.Timber.tag("Sink").w("underrun buffer=${bufferSizeMs}ms sinceFeed=${elapsedSinceLastFeedMs}ms pos=${t.currentPlaybackPositionMs}")
            }
            override fun onAudioSinkError(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, e: Exception) { timber.log.Timber.tag("Sink").e(e, "sink error pos=${t.currentPlaybackPositionMs}") }
            override fun onAudioCodecError(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, e: Exception) { timber.log.Timber.tag("Sink").e(e, "codec error") }
        })
        player.addListener(object : Player.Listener {
            private var lastBook: String? = null
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val b = mediaItem?.mediaId?.substringBefore('#')
                if (b != lastBook) { if (lastBook != null) pausedAt = 0; lastBook = b; com.fitzy.torio.audio.dsp.PureVoiceState.levelerReset = true }
            }
            override fun onAudioSessionIdChanged(audioSessionId: Int) = dsp.attach(audioSessionId, c.settings.dspOn)
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady) { pausedAt = System.currentTimeMillis(); return }
                if (pausedAt > 0 && c.settings.autoRewind) {
                    val back = AutoRewind.resumePosition(player.currentPosition, System.currentTimeMillis() - pausedAt, 0)
                    if (back < player.currentPosition) player.seekTo(back)
                }
                pausedAt = 0
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) startSaver() else { saver?.cancel(); scope.launch { saveNow() } }
            }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) { timber.log.Timber.tag("Player").e(error, "player error ${error.errorCodeName}") }
            override fun onPositionDiscontinuity(o: Player.PositionInfo, n: Player.PositionInfo, reason: Int) {
                timber.log.Timber.tag("Player").i("discontinuity reason=$reason item ${o.mediaItemIndex}@${o.positionMs} -> ${n.mediaItemIndex}@${n.positionMs}")
            }
            override fun onSkipSilenceEnabledChanged(skipSilenceEnabled: Boolean) { timber.log.Timber.tag("Player").i("skipSilence=$skipSilenceEnabled pos=${player.currentPosition}") }
            override fun onPlaybackStateChanged(state: Int) {
                timber.log.Timber.tag("Player").i("state=$state playWhenReady=${player.playWhenReady} pos=${player.currentPosition} buffered=${player.bufferedPosition}")
                if (state == Player.STATE_READY) {
                    dsp.attach(player.audioSessionId, c.settings.dspOn)
                    val i = player.currentMediaItemIndex
                    val d = player.duration
                    val id = player.currentMediaItem?.mediaId?.substringBefore('#')
                    if (id != null && d > 0) scope.launch { c.db.bookDao().setDuration(id, i, d) }
                }
                if (state == Player.STATE_ENDED) scope.launch { saveNow(finished = true) }
            }
        })
    }

    private fun startSaver() {
        saver?.cancel()
        saver = scope.launch { while (isActive) { saveNow(); delay(3_000) } }
    }

    private suspend fun saveNow(finished: Boolean = false) {
        val c = (application as TorioApp).container
        val item = player.currentMediaItem ?: return
        val bookId = item.mediaId.substringBefore('#')
        // Read the player before suspending: after the query it may already hold a different book.
        val idx = player.currentMediaItemIndex
        val pos = player.currentPosition.coerceAtLeast(0)
        val curDur = player.duration.coerceAtLeast(0)
        val tracks = c.db.bookDao().tracks(bookId)
        // Durations are learned as tracks load; guess unknown ones from the average so percent doesn't jump or hit 100 early.
        val known = tracks.filter { it.durationMs > 0 }.map { it.durationMs }
        val avg = if (known.isNotEmpty()) known.average().toLong() else curDur
        fun len(i: Int) = tracks.getOrNull(i)?.durationMs?.takeIf { it > 0 } ?: avg
        val before = (0 until idx).sumOf { len(it) }
        val total = tracks.indices.sumOf { len(it) }.coerceAtLeast(curDur)
        val abs = before + pos
        val pct = if (total > 0) ((abs * 100) / total).toInt().coerceIn(0, 100) else 0
        val done = finished || (idx == tracks.lastIndex && pct >= 99)
        c.sync.saveProgress(ProgressEntity(bookId, idx, pos, abs, total, if (done) 100 else pct, done))
        c.settings.lastBookId = bookId
    }

    override fun onGetSession(info: MediaSession.ControllerInfo) = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!player.playWhenReady) stopSelf()
    }

    override fun onDestroy() {
        runBlocking { withTimeoutOrNull(500) { saveNow() } }
        sleepJob?.cancel(); getSystemService(android.hardware.SensorManager::class.java).unregisterListener(shakeListener)
        scope.cancel(); dsp.release(); btOptimizer?.stop()
        session?.release(); player.release(); session = null
        super.onDestroy()
    }
}
