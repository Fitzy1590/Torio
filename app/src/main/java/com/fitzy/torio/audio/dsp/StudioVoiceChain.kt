package com.fitzy.torio.audio.dsp

import kotlin.math.*

/**
 * Mono 32-bit float voice chain (one instance per channel):
 * 80 Hz 4th-order high-pass -> chest warmth (180 Hz) -> split-band de-esser 5-8 kHz with lookahead -> linear-phase 2.5 kHz formant FIR -> soft limiter.
 * Pure Kotlin, no Android types. Warmth is a static shelf, not a tracking filter.
 */
class StudioVoiceChain(private val sr: Int, formantDb: Float = 6.5f) {
    private class Biquad(val b0: Double, val b1: Double, val b2: Double, a0: Double, val a1: Double, val a2: Double) {
        private val n0 = b0 / a0; private val n1 = b1 / a0; private val n2 = b2 / a0; private val d1 = a1 / a0; private val d2 = a2 / a0
        private var z1 = 0.0; private var z2 = 0.0
        fun p(x: Double): Double { val y = n0 * x + z1; z1 = n1 * x - d1 * y + z2; z2 = n2 * x - d2 * y; return y }
    }
    private fun hp(f: Double, q: Double = 0.7071): Biquad { val w = 2 * PI * f / sr; val c = cos(w); val a = sin(w) / (2 * q); return Biquad((1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + a, -2 * c, 1 - a) }
    private fun lp(f: Double, q: Double = 0.7071): Biquad { val w = 2 * PI * f / sr; val c = cos(w); val a = sin(w) / (2 * q); return Biquad((1 - c) / 2, 1 - c, (1 - c) / 2, 1 + a, -2 * c, 1 - a) }
    private fun peak(f: Double, db: Double, q: Double): Biquad { val A = 10.0.pow(db / 40); val w = 2 * PI * f / sr; val c = cos(w); val a = sin(w) / (2 * q); return Biquad(1 + a * A, -2 * c, 1 - a * A, 1 + a / A, -2 * c, 1 - a / A) }

    private val rumble = hp(80.0, 0.5412); private val rumble2 = hp(80.0, 1.3066)   // 4th-order Butterworth
    private val warmth = peak(180.0, 2.0, 0.8)
    private val sibHp = hp(5000.0); private val sibLp = lp(8000.0)
    private val look = max(1, sr / 1000)                       // 1 ms lookahead
    private val dx = DoubleArray(look); private val db = DoubleArray(look); private var di = 0
    private var env = 0.0
    private val atk = exp(-1.0 / (0.0005 * sr)); private val rel = exp(-1.0 / (0.03 * sr))
    private val fir = formantImpulse(sr, formantDb).map { it.toDouble() }.toDoubleArray()
    private val hist = DoubleArray(fir.size); private var hi = 0

    val latencySamples: Int = look + (fir.size - 1) / 2

    fun process(input: Float): Float {
        var x = warmth.p(rumble2.p(rumble.p(input.toDouble())))
        val band = sibLp.p(sibHp.p(x))
        // Detector sees the undelayed band; the audio is read `look` samples later so gain is already down when the peak arrives.
        val a = abs(band); env = if (a > env) atk * env + (1 - atk) * a else rel * env + (1 - rel) * a
        val over = env / THRESH
        val gain = if (over > 1.0) over.pow(1.0 / RATIO - 1.0) else 1.0
        val delayedX = dx[di]; val delayedBand = db[di]; dx[di] = x; db[di] = band; di = (di + 1) % look
        x = delayedX - delayedBand * (1.0 - gain)
        hist[hi] = x
        var acc = 0.0; var k = hi
        for (t in fir.indices) { acc += fir[t] * hist[k]; k = if (k == 0) hist.size - 1 else k - 1 }
        hi = (hi + 1) % hist.size
        return softLimit(acc).toFloat()
    }

    private fun softLimit(v: Double): Double { val m = abs(v); return if (m <= KNEE) v else sign(v) * (KNEE + (1 - KNEE) * tanh((m - KNEE) / (1 - KNEE))) }

    companion object {
        private const val THRESH = 0.03   // about -30 dBFS of band energy
        private const val RATIO = 4.0
        private const val KNEE = 0.9
        private const val TAPS = 255

        /** Symmetric (linear-phase) FIR: unit impulse at the centre plus (g-1) x a Hamming-windowed 1.8-3.4 kHz band-pass. */
        fun formantImpulse(sr: Int, gainDb: Float): FloatArray {
            val g = 10.0.pow(gainDb / 20.0); val m = (TAPS - 1) / 2
            val f1 = 1800.0 / sr; val f2 = 3400.0 / sr
            return FloatArray(TAPS) { i ->
                val n = i - m
                val ideal = if (n == 0) 2 * (f2 - f1) else (sin(2 * PI * f2 * n) - sin(2 * PI * f1 * n)) / (PI * n)
                val w = 0.54 - 0.46 * cos(2 * PI * i / (TAPS - 1))
                ((if (n == 0) 1.0 else 0.0) + (g - 1) * ideal * w).toFloat()
            }
        }
    }
}
