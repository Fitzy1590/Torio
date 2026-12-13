package com.fitzy.torio.audio.dsp

import kotlin.math.*

/**
 * Mono 32-bit float voice chain (one instance per channel):
 * 80 Hz 4th-order high-pass -> chest warmth (180 Hz) -> split-band de-esser 5-8 kHz with lookahead -> linear-phase 2.5 kHz formant FIR (no limiter here; [PeakLimiter] runs after the channel mix).
 * Pure Kotlin, no Android types. Phase 5 adds: pitch-tracked chest warmth (120-250 Hz), optional harmonic exciter, a fixed
 * multi-band linear-phase FIR (250-800 Hz -1.5 dB, 800-1.8k +0.5, formant, 3.4-5k +1.5), and a Speaker profile
 * (extra warmth, 100 Hz high-pass, 2:1 compressor). [speaker] and [exciterOn] may be changed from another thread.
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
    /** Peaking filter whose centre and gain can move while keeping its state (no clicks). */
    private inner class MovingPeak {
        private var b0 = 1.0; private var b1 = 0.0; private var b2 = 0.0; private var a1 = 0.0; private var a2 = 0.0
        private var z1 = 0.0; private var z2 = 0.0
        fun set(f: Double, db: Double, q: Double) {
            val A = 10.0.pow(db / 40); val w = 2 * PI * f / sr; val c = cos(w); val al = sin(w) / (2 * q); val a0 = 1 + al / A
            b0 = (1 + al * A) / a0; b1 = -2 * c / a0; b2 = (1 - al * A) / a0; a1 = -2 * c / a0; a2 = (1 - al / A) / a0
        }
        fun p(x: Double): Double { val y = b0 * x + z1; z1 = b1 * x - a1 * y + z2; z2 = b2 * x - a2 * y; return y }
    }
    private val warmth = MovingPeak().also { it.set(180.0, 2.0, 0.8) }
    @Volatile var speaker = false
    @Volatile var exciterOn = false
    private var sp = 0.0                                          // smoothed speaker blend 0..1
    private val spStep = 1.0 / (0.02 * sr)
    private val rumbleSp = hp(100.0)
    private val exHp = hp(4000.0); private val exHp2 = hp(6000.0)
    private var cEnv = 0.0
    // Speech-level estimate: de-esser and compressor thresholds scale with how loud this narrator actually is (REF_LVL = the level the fixed thresholds were tuned for).
    private var lvlEnv = 0.0; private var speech = REF_LVL
    private val lvlA = 1.0 - exp(-1.0 / (0.03 * sr)); private val speechA = 1.0 / (2.0 * sr)
    private val cAtk = exp(-1.0 / (0.005 * sr)); private val cRel = exp(-1.0 / (0.12 * sr))
    // Pitch tracker for the warmth band: 350 Hz low-pass, decimate to ~12 kHz, normalised autocorrelation every 10 ms.
    private val trkLp = lp(350.0)
    private val dec = max(1, sr / 12000); private val dsr = sr.toDouble() / dec
    private val minLag = (dsr / 300).toInt(); private val maxLag = (dsr / 80).toInt()
    private val ring = DoubleArray(TRK_W + maxLag + 2); private var ri = 0; private var decCnt = 0; private var updCnt = 0
    private var wFreq = 180.0; private var wGain = 2.0
    private val sibHp = hp(5000.0); private val sibLp = lp(8000.0)
    private val look = max(1, sr / 1000)                       // 1 ms lookahead
    private val dx = DoubleArray(look); private val db = DoubleArray(look); private var di = 0
    private var env = 0.0
    private val atk = exp(-1.0 / (0.0005 * sr)); private val rel = exp(-1.0 / (0.03 * sr))
    private val fir = formantImpulse(sr, formantDb).map { it.toDouble() }.toDoubleArray()
    private val hist = DoubleArray(fir.size); private var hi = 0

    val latencySamples: Int = look + (fir.size - 1) / 2

    fun process(input: Float): Float {
        var x = rumble2.p(rumble.p(input.toDouble()))
        track(x)
        lvlEnv += (abs(x) - lvlEnv) * lvlA
        if (lvlEnv > LVL_GATE) speech += (lvlEnv - speech) * speechA
        val scale = (speech / REF_LVL).coerceIn(0.15, 2.0)
        sp += (if (speaker) spStep else -spStep); sp = sp.coerceIn(0.0, 1.0)
        x = warmth.p(x)
        if (sp > 0.0) x += sp * (rumbleSp.p(x) - x) else rumbleSp.p(x)
        if (exciterOn) {
            val g = 4.0 * exHp.p(x)
            x += EXCITER_MIX * exHp2.p((tanh(g) + 0.3 * g * g / (1 + abs(g))) / 4.0)
        } else { exHp.p(x); exHp2.p(0.0) }
        val band = sibLp.p(sibHp.p(x))
        // Detector sees the undelayed band; the audio is read `look` samples later so gain is already down when the peak arrives.
        val a = abs(band); env = if (a > env) atk * env + (1 - atk) * a else rel * env + (1 - rel) * a
        val over = env / (THRESH * scale)
        val gain = if (over > 1.0) over.pow(1.0 / RATIO - 1.0) else 1.0
        val delayedX = dx[di]; val delayedBand = db[di]; dx[di] = x; db[di] = band; di = (di + 1) % look
        x = delayedX - delayedBand * (1.0 - gain)
        val ax = abs(x); cEnv = if (ax > cEnv) cAtk * cEnv + (1 - cAtk) * ax else cRel * cEnv + (1 - cRel) * ax
        if (cEnv > C_THRESH * scale) x *= (cEnv / (C_THRESH * scale)).pow(sp * (1.0 / C_RATIO - 1.0))   // speaker-only 2:1 compressor, faded in with [sp]
        hist[hi] = x
        var acc = 0.0; var k = hi
        for (t in fir.indices) { acc += fir[t] * hist[k]; k = if (k == 0) hist.size - 1 else k - 1 }
        hi = (hi + 1) % hist.size
        return acc.toFloat()
    }

    /** Feeds the pitch tracker; every 10 ms moves the warmth peak towards the voice fundamental (clamped 120-250 Hz). */
    private fun track(x: Double) {
        val t = trkLp.p(x)
        if (++decCnt >= dec) { decCnt = 0; ring[ri] = t; ri = (ri + 1) % ring.size }
        if (++updCnt < sr / 100) return
        updCnt = 0
        val n = ring.size
        fun at(k: Int) = ring[((ri - 1 - k) % n + n) % n]
        var e0 = 0.0; for (k in 0 until TRK_W) e0 += at(k) * at(k)
        var bestLag = 0; var best = 0.0
        if (e0 / TRK_W > 1e-6) for (lag in minLag..maxLag) {
            var c = 0.0; var el = 0.0
            for (k in 0 until TRK_W) { val y = at(k + lag); c += at(k) * y; el += y * y }
            val r = c / sqrt(e0 * el + 1e-12)
            if (r > best) { best = r; bestLag = lag }
        }
        val voiced = best > 0.6 && bestLag > 0
        val tf = if (voiced) (dsr / bestLag).coerceIn(120.0, 250.0) else 180.0
        val tg = (if (voiced) 3.0 else 2.0) + 1.0 * sp
        wFreq += 0.1 * (tf - wFreq); wGain += 0.1 * (tg - wGain)
        warmth.set(wFreq, wGain, 0.8)
    }

    companion object {
        private const val THRESH = 0.03   // about -30 dBFS of band energy
        private const val RATIO = 4.0
        private const val REF_LVL = 0.1       // mean |x| of speech at about -18 LUFS
        private const val LVL_GATE = 0.003    // about -50 dBFS: pauses do not move the speech-level estimate
        private const val TAPS = 255
        private const val TRK_W = 200
        private const val EXCITER_MIX = 0.15   // about -16 dB; the nonlinearity output is ~linear for quiet input, saturates near 0.25
        private const val C_THRESH = 0.06      // about -24 dBFS
        private const val C_RATIO = 2.0

        /** Symmetric (linear-phase) FIR: unit impulse at the centre plus (g-1) x a Hamming-windowed band-pass per band (low Hz, high Hz, dB). */
        fun bandImpulse(sr: Int, bands: List<Triple<Double, Double, Double>>): FloatArray {
            val m = (TAPS - 1) / 2
            return FloatArray(TAPS) { i ->
                val n = i - m
                val w = 0.54 - 0.46 * cos(2 * PI * i / (TAPS - 1))
                var v = if (n == 0) 1.0 else 0.0
                for ((lo, hi, db) in bands) {
                    val f1 = lo / sr; val f2 = hi / sr
                    val ideal = if (n == 0) 2 * (f2 - f1) else (sin(2 * PI * f2 * n) - sin(2 * PI * f1 * n)) / (PI * n)
                    v += (10.0.pow(db / 20.0) - 1) * ideal * w
                }
                v.toFloat()
            }
        }

        /** Formant band 1.8-3.4 kHz at [gainDb] plus the fixed 250-800 / 800-1800 / 3400-5000 Hz shaping bands. */
        fun formantImpulse(sr: Int, gainDb: Float): FloatArray = bandImpulse(sr, listOf(
            Triple(250.0, 800.0, -1.5), Triple(800.0, 1800.0, 0.5), Triple(1800.0, 3400.0, gainDb.toDouble()), Triple(3400.0, 5000.0, 1.5)))
    }
}
