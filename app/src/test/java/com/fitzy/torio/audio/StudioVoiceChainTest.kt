package com.fitzy.torio.audio

import com.fitzy.torio.audio.dsp.StudioVoiceChain
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class StudioVoiceChainTest {
    private val sr = 48_000
    private fun tone(f: Double, amp: Double, n: Int = sr) = FloatArray(n) { (amp * sin(2 * PI * f * it / sr)).toFloat() }
    private fun run(x: FloatArray, c: StudioVoiceChain = StudioVoiceChain(sr)) = FloatArray(x.size) { c.process(x[it]) }
    /** RMS of the steady-state second half. */
    private fun rms(x: FloatArray): Double { val h = x.size / 2; var s = 0.0; for (i in h until x.size) s += x[i] * x[i].toDouble(); return sqrt(s / (x.size - h)) }
    private fun gainDb(f: Double, amp: Double = 0.05, c: StudioVoiceChain = StudioVoiceChain(sr)): Double { val x = tone(f, amp); return 20 * log10(rms(run(x, c)) / rms(x)) }

    @Test fun rumbleBelow80HzIsCut() = assertTrue(gainDb(40.0) < -12.0)
    @Test fun midBandPassesNearUnity() = assertEquals(0.0, gainDb(700.0), 1.5)
    @Test fun formantBoostIsAboutPlus6_5dB() = assertEquals(6.5, gainDb(2500.0), 1.5)
    @Test fun chestWarmthLiftsLowVoice() = assertTrue(gainDb(180.0) > gainDb(700.0) + 0.5)
    @Test fun deEsserReducesLoudSibilants() {
        val loud = gainDb(6500.0, 0.5); val quiet = gainDb(6500.0, 0.02)
        assertTrue("loud $loud quiet $quiet", loud < quiet - 3.0)
    }
    @Test fun neverClips() {
        val y = run(tone(2500.0, 3.0))
        assertTrue(y.all { abs(it) <= 1f })
    }
    @Test fun formantFilterIsLinearPhase() {
        val h = StudioVoiceChain.formantImpulse(sr, 6.5f)
        for (i in 0 until h.size / 2) assertEquals(h[i], h[h.size - 1 - i], 1e-6f)
    }
    @Test fun latencyIsReported() = assertTrue(StudioVoiceChain(sr).latencySamples in 1..400)
}
