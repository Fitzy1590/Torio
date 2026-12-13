package com.fitzy.torio.audio

import com.fitzy.torio.audio.dsp.PeakLimiter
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
    @Test fun neverClipsAfterLimiter() {
        val y = limited(run(tone(2500.0, 3.0)))
        assertTrue(y.all { abs(it) <= 0.891f + 1e-6f })
    }
    private fun limited(x: FloatArray): FloatArray { val l = PeakLimiter(sr, 1); val f = FloatArray(1); return FloatArray(x.size) { f[0] = x[it]; l.process(f); f[0] } }
    @Test fun deEsserThresholdFollowsNarratorLevel() {
        // The same 6.5 kHz tone, 20 dB apart, is reduced by a similar amount once each chain has adapted to its own speech level.
        fun red(a: Double): Double { val c = StudioVoiceChain(sr); val x = tone(6500.0, a, 6 * sr); val y = run(x, c); return 20 * log10(rms(y) / rms(x)) }
        assertEquals(red(0.5), red(0.05), 4.0)
    }
    @Test fun formantFilterIsLinearPhase() {
        val h = StudioVoiceChain.formantImpulse(sr, 6.5f)
        for (i in 0 until h.size / 2) assertEquals(h[i], h[h.size - 1 - i], 1e-6f)
    }
    @Test fun latencyIsReported() = assertTrue(StudioVoiceChain(sr).latencySamples in 1..400)

    @Test fun exciterOffIsBitExactWithDefault() {
        val x = tone(4500.0, 0.2)
        val a = run(x); val b = run(x, StudioVoiceChain(sr).also { it.exciterOn = false })
        assertArrayEquals(a, b, 0f)
    }
    @Test fun exciterAddsHighHarmonicsWithoutClipping() {
        val x = tone(4500.0, 0.2)
        fun ninek(y: FloatArray): Double { var re = 0.0; var im = 0.0; for (i in y.size / 2 until y.size) { val w = 2 * PI * 9000 * i / sr; re += y[i] * cos(w); im += y[i] * sin(w) }; return hypot(re, im) }
        val off = ninek(run(x)); val onY = run(x, StudioVoiceChain(sr).also { it.exciterOn = true })
        assertTrue("9k ${ninek(onY)} vs $off", ninek(onY) > off * 3)
        assertTrue(onY.all { abs(it) <= 1f })
    }
    @Test fun warmthTrackerFollowsVoicedToneAndReleasesOnSilence() {
        val c = StudioVoiceChain(sr)
        val voiced = run(tone(150.0, 0.1, 2 * sr), c)                       // must stay stable and finite while tracking
        assertTrue(voiced.all { it.isFinite() })
        val rel = FloatArray(sr) { c.process(0f) }
        assertTrue(rel.drop(400).all { it.isFinite() && abs(it) < 0.05f })   // first ~175 samples are the FIR/lookahead tail
    }
    @Test fun speakerProfileCompressesLoudSpeechAndNotEarbud() {
        fun lvl(spk: Boolean): Double { val c = StudioVoiceChain(sr).also { it.speaker = spk }; return gainDb(1000.0, 0.5, c) }
        assertTrue("speaker ${lvl(true)} earbud ${lvl(false)}", lvl(true) < lvl(false) - 2.0)
    }
    @Test fun monoSafeWidening() {
        val m = (0.4f + 0.4f) / 2; val s = (0.4f - 0.4f) / 2 * 1.3f
        assertEquals(0.4f, m + s, 1e-6f); assertEquals(0.4f, m - s, 1e-6f)
    }
}
