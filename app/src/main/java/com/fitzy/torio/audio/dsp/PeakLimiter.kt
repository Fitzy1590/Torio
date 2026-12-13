package com.fitzy.torio.audio.dsp

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max

/**
 * Stereo-linked lookahead peak limiter. Output samples never exceed [ceiling]. The audio is delayed by [latencySamples];
 * gain is the window minimum of the needed gain, with exponential release, then smoothed by a boxcar of the same length,
 * so gain is already down when a peak arrives and no sample is clipped. Pure Kotlin.
 */
class PeakLimiter(sampleRate: Int, private val channels: Int, private val ceiling: Float = 0.891f, releaseMs: Double = 80.0) {
    private val len = max(2, (sampleRate * 0.0015).toInt())            // 1.5 ms lookahead
    val latencySamples = len - 1
    private val delay = Array(channels) { FloatArray(len) }
    private val need = DoubleArray(len) { 1.0 }                        // needed gain over the last [len] frames
    private val held = DoubleArray(len) { 1.0 }                        // after window-min + release, boxcar input
    private var i = 0; private var sum = len.toDouble(); private var rel = 1.0
    private val relK = 1.0 - exp(-1.0 / (releaseMs / 1000.0 * sampleRate))

    /** In-place: replaces [frame] (one sample per channel) with the delayed, limited frame. */
    fun process(frame: FloatArray) {
        var peak = 0f
        for (c in 0 until channels) peak = max(peak, abs(frame[c]))
        need[i] = if (peak > ceiling) ceiling.toDouble() / peak else 1.0
        var m = 1.0; for (k in 0 until len) if (need[k] < m) m = need[k]
        rel = minOf(m, rel + (1.0 - rel) * relK)                       // instant down, slow up
        sum += rel - held[i]; held[i] = rel
        val g = (sum / len).toFloat()
        val j = (i + 1) % len                                          // oldest stored frame = written len-1 frames ago
        for (c in 0 until channels) { delay[c][i] = frame[c]; frame[c] = delay[c][j] * g }
        i = (i + 1) % len
    }
}
