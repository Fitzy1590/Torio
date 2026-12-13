package com.fitzy.torio.audio.dsp

import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.tan

/**
 * Slow speech-level normaliser. Measures K-weighted loudness (ITU-R BS.1770 filters) in 200 ms blocks, ignores pauses
 * (absolute gate -50 LUFS, relative gate 10 LU under the running estimate), keeps a running estimate of speech loudness
 * (about 15 s memory) and moves a gain towards [targetLufs] at most [MAX_DB_PER_S] dB per second, clamped to +-[MAX_GAIN_DB].
 * The estimate is a mean of block levels in dB, not a gated BS.1770 integral. Pure Kotlin, no Android types.
 */
class LoudnessLeveler(private val sr: Int, private val channels: Int, var targetLufs: Double = -18.0) {
    private class Bq(val b0: Double, val b1: Double, val b2: Double, val a1: Double, val a2: Double) {
        private var z1 = 0.0; private var z2 = 0.0
        fun p(x: Double): Double { val y = b0 * x + z1; z1 = b1 * x - a1 * y + z2; z2 = b2 * x - a2 * y; return y }
    }
    private fun shelf(): Bq {
        val vh = 10.0.pow(3.999843853973347 / 20); val vb = vh.pow(0.4996667741545416); val q = 0.7071752369554196
        val k = tan(PI * 1681.9744509555319 / sr); val a0 = 1 + k / q + k * k
        return Bq((vh + vb * k / q + k * k) / a0, 2 * (k * k - vh) / a0, (vh - vb * k / q + k * k) / a0, 2 * (k * k - 1) / a0, (1 - k / q + k * k) / a0)
    }
    private fun highPass(): Bq {
        val q = 0.5003270373238773; val k = tan(PI * 38.13547087613982 / sr); val a0 = 1 + k / q + k * k
        return Bq(1.0, -2.0, 1.0, 2 * (k * k - 1) / a0, (1 - k / q + k * k) / a0)
    }
    private val f1 = Array(channels) { shelf() }; private val f2 = Array(channels) { highPass() }
    private val block = sr / 5
    private var cnt = 0; private var sumSq = 0.0
    private var n = 0; private var est = -70.0
    private var gDb = 0.0; private var targetDb = 0.0; private var lin = 1.0f; private var tick = 0
    private val step = MAX_DB_PER_S / sr * UPDATE

    /** Running speech loudness estimate in LUFS (about -70 until speech has been heard). */
    val estimateLufs: Double get() = est
    val gainDb: Double get() = gDb

    /** Takes over another instance's state (used when the sample rate changes between tracks). */
    fun seed(o: LoudnessLeveler) { est = o.est; n = o.n; targetDb = o.targetDb; gDb = o.gDb; lin = o.lin }

    fun reset() { n = 0; est = -70.0; gDb = 0.0; targetDb = 0.0; lin = 1.0f; cnt = 0; sumSq = 0.0 }

    /** Feeds one frame (one sample per channel) and returns the linear gain to apply to it. */
    fun process(frame: FloatArray): Float {
        for (c in 0 until channels) { val y = f2[c].p(f1[c].p(frame[c].toDouble())); sumSq += y * y }
        if (++cnt >= block) {
            val ms = sumSq / block * (if (channels == 1) 2.0 else 1.0)        // mono counts as dual mono
            val lufs = -0.691 + 10 * log10(ms + 1e-12)
            if (lufs > -50.0 && (n < 5 || lufs > est - 10.0)) {
                n++; est += (lufs - est) * maxOf(1.0 / n, 1.0 / WINDOW_BLOCKS)
                if (n >= 2) targetDb = (targetLufs - est).coerceIn(-MAX_GAIN_DB, MAX_GAIN_DB)
            }
            cnt = 0; sumSq = 0.0
        }
        if (++tick >= UPDATE) {
            tick = 0
            gDb += (targetDb - gDb).coerceIn(-step, step)
            lin = 10.0.pow(gDb / 20).toFloat()
        }
        return lin
    }

    private companion object { const val MAX_GAIN_DB = 12.0; const val MAX_DB_PER_S = 2.0; const val WINDOW_BLOCKS = 75.0; const val UPDATE = 64 }
}
