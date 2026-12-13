package com.fitzy.torio.audio

import com.fitzy.torio.audio.dsp.LoudnessLeveler
import com.fitzy.torio.audio.dsp.PeakLimiter
import com.fitzy.torio.audio.dsp.ToInt16DitherProcessor
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class LimiterAndLevelerTest {
    private val sr = 48_000
    private fun speechLike(amp: Double, secs: Int): FloatArray = FloatArray(sr * secs) { i ->   // 150 Hz + 1 kHz + 2.5 kHz, 60 percent duty "words" with pauses
        val t = i.toDouble() / sr; val word = if ((t * 2).toInt() % 5 < 3) 1.0 else 0.0
        (amp * word * (0.6 * sin(2 * PI * 150 * t) + 0.3 * sin(2 * PI * 1000 * t) + 0.1 * sin(2 * PI * 2500 * t))).toFloat()
    }

    @Test fun limiterNeverExceedsCeilingEvenOnSuddenLoudBurst() {
        val l = PeakLimiter(sr, 2); val f = FloatArray(2); var peak = 0f
        for (i in 0 until sr) { val a = if (i in 20_000..20_050) 8f else 0.2f; f[0] = a * sin(i * 0.3f); f[1] = -a * sin(i * 0.3f); l.process(f); peak = max(peak, max(abs(f[0]), abs(f[1]))) }
        assertTrue("peak $peak", peak <= 0.891f + 1e-6f)
    }

    @Test fun limiterIsTransparentBelowCeiling() {
        val l = PeakLimiter(sr, 1); val f = FloatArray(1); val x = FloatArray(4000) { (0.3 * sin(it * 0.05)).toFloat() }
        val y = FloatArray(x.size) { f[0] = x[it]; l.process(f); f[0] }
        for (i in l.latencySamples until x.size) assertEquals(x[i - l.latencySamples], y[i], 1e-6f)
    }

    @Test fun limiterRecoversGainAfterPeak() {
        val l = PeakLimiter(sr, 1); val f = FloatArray(1); var last = 0f
        for (i in 0 until 2 * sr) { f[0] = if (i == 1000) 4f else 0.3f; l.process(f); last = f[0] }
        assertEquals(0.3f, last, 0.01f)
    }

    private fun levelled(amp: Double): Pair<Double, Double> {
        val x = speechLike(amp, 40); val lv = LoudnessLeveler(sr, 1); val f = FloatArray(1)
        val y = FloatArray(x.size) { f[0] = x[it]; lv.process(f) * x[it] }
        fun rmsOver(a: FloatArray, from: Int): Double { var s = 0.0; var n = 0; for (i in from until a.size) if (abs(a[i]) > 1e-4f) { s += a[i] * a[i].toDouble(); n++ }; return 20 * log10(sqrt(s / n)) }
        return rmsOver(x, 30 * sr) to rmsOver(y, 30 * sr)
    }

    @Test fun levelerBringsQuietAndLoudBooksCloser() {
        val (qIn, qOut) = levelled(0.03); val (lIn, lOut) = levelled(0.5)
        assertTrue("in spread ${lIn - qIn}, out spread ${lOut - qOut}", abs(lOut - qOut) < abs(lIn - qIn) / 2)
    }

    @Test fun levelerLeavesOnTargetSpeechAlone() {
        val (i, o) = levelled(0.2); // about -18 LUFS-ish: gain must stay small
        assertEquals(i, o, 6.0)
    }

    @Test fun levelerIgnoresSilence() {
        val lv = LoudnessLeveler(sr, 1); val f = FloatArray(1)
        repeat(10 * sr) { f[0] = 0f; lv.process(f) }
        assertEquals(0.0, lv.gainDb, 1e-9)
    }

    @Test fun levelerGainIsClampedAndSlewLimited() {
        val lv = LoudnessLeveler(sr, 1); val f = FloatArray(1); val x = speechLike(0.01, 30)
        repeat(5 * sr) { f[0] = x[it]; lv.process(f) }
        assertTrue("gain ${lv.gainDb}", lv.gainDb in 0.0..10.5)       // 2 dB/s for 5 s
        repeat(25 * sr) { f[0] = x[it + 5 * sr]; lv.process(f) }
        assertEquals(12.0, lv.gainDb, 0.01)
    }

    @Test fun ditherQuantiserRoundsAndClamps() {
        assertEquals(0, ToInt16DitherProcessor.quantize(0f, 0f).toInt())
        assertEquals(32767, ToInt16DitherProcessor.quantize(2f, 1f).toInt())
        assertEquals(-32768, ToInt16DitherProcessor.quantize(-2f, -1f).toInt())
        assertEquals(16384, ToInt16DitherProcessor.quantize(0.5f, 0f).toInt())
    }
}
