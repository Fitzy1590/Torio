package com.fitzy.torio.player

import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.os.Build

/**
 * Voice clarity chain on the player's audio session: presence EQ (cut rumble, lift 1-4 kHz),
 * gentle compression, a small loudness lift; plus an optional "isolate voice" mode (EQ + expander).
 * Follows RootlessJamesDSP-style parametric EQ + compressor ideas using stock AudioEffect APIs.
 */
class VoiceDspEnhancer {
    private var eq: Equalizer? = null
    private var loud: LoudnessEnhancer? = null
    private var dyn: DynamicsProcessing? = null
    private var session = 0
    private var clarity = false
    var isolateOn = false

    fun attach(audioSessionId: Int, enabled: Boolean) {
        if (audioSessionId == 0) return
        if (audioSessionId != session) { release(); session = audioSessionId }
        runCatching { if (eq == null) eq = Equalizer(0, audioSessionId) }
        runCatching { if (loud == null) loud = LoudnessEnhancer(audioSessionId) }
        if (dyn == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) runCatching { dyn = buildDynamics(audioSessionId) }
        setEnabled(enabled)
    }

    fun setEnabled(on: Boolean) { clarity = on; apply() }
    fun setIsolate(on: Boolean) { isolateOn = on; apply() }

    private fun apply() {
        val fx = clarity || isolateOn
        runCatching { eq?.let { e -> if (fx) applyCurve(e); e.enabled = fx } }
        runCatching { loud?.apply { setTargetGain(if (clarity) 200 else 0); enabled = clarity } }
        runCatching { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) dyn?.let { d -> tuneDynamics(d); d.enabled = fx } }
    }

    private fun applyCurve(e: Equalizer) {
        val range = e.bandLevelRange
        val lo = range[0]; val hi = range[1]
        val narrator = (0 until e.numberOfBands).minByOrNull { Math.abs(e.getCenterFreq(it.toShort()) / 1000 - 2500) }
        for (b in 0 until e.numberOfBands) {
            val hz = e.getCenterFreq(b.toShort()) / 1000
            var gain = 0
            if (clarity) gain += when {
                b == narrator -> 350     // narrator boost: band nearest 2.5 kHz, +3.5 dB (gentle; +6.5 sounded harsh)
                hz < 90 -> -500          // rumble
                hz < 250 -> -200         // mud
                hz in 1000..5000 -> 150  // intelligibility
                else -> 0
            }
            if (isolateOn) gain += when {   // music lives below the voice band and in the top octaves
                hz < 120 -> -600
                hz > 6000 -> -600
                else -> 0
            }
            e.setBandLevel(b.toShort(), gain.coerceIn(lo.toInt(), hi.toInt()).toShort())
        }
    }

    /** Clarity = gentle 2:1 compression. Isolate = downward expander that ducks quiet background music/noise. */
    @androidx.annotation.RequiresApi(Build.VERSION_CODES.P)
    private fun tuneDynamics(d: DynamicsProcessing) {
        for (ch in 0 until 2) {
            val band = d.getMbcByChannelIndex(ch).getBand(0)
            band.isEnabled = true
            band.cutoffFrequency = 20000f
            band.attackTime = 20f; band.releaseTime = 250f; band.kneeWidth = 6f
            if (clarity) { band.ratio = 2f; band.threshold = -30f; band.postGain = 2f }
            else { band.ratio = 1f; band.threshold = 0f; band.postGain = 0f }
            if (isolateOn) { band.noiseGateThreshold = -42f; band.expanderRatio = 4f }
            else { band.noiseGateThreshold = -90f; band.expanderRatio = 1f }
            d.setMbcBandByChannelIndex(ch, 0, band)
        }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.P)
    private fun buildDynamics(session: Int): DynamicsProcessing {
        val cfg = DynamicsProcessing.Config.Builder(
            DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2, false, 0, true, 1, false, 0, true,
        ).build()
        val d = DynamicsProcessing(0, session, cfg)
        for (ch in 0 until 2) {
            d.getLimiterByChannelIndex(ch).let { lim ->
                lim.isEnabled = true; lim.threshold = -2f; lim.ratio = 10f
                lim.attackTime = 1f; lim.releaseTime = 60f
                d.setLimiterByChannelIndex(ch, lim)
            }
        }
        return d
    }

    fun release() {
        runCatching { eq?.release() }; runCatching { loud?.release() }; runCatching { dyn?.release() }
        eq = null; loud = null; dyn = null; session = 0
    }
}
