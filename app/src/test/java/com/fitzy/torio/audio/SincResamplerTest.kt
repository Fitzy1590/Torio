package com.fitzy.torio.audio

import com.fitzy.torio.audio.dsp.SincResampler
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class SincResamplerTest {
    private fun sine(f: Double, rate: Int, n: Int) = FloatArray(n) { sin(2 * PI * f * it / rate).toFloat() }

    @Test fun upsample44100to48000KeepsSineInPhaseAndAmplitude() {
        val r = SincResampler(44100, 48000, 1)
        val out = r.process(sine(1000.0, 44100, 44100), 0, 44100) + r.flush()
        assertTrue(out.size in 47_900..48_100)
        var maxErr = 0.0
        for (m in 2000 until 40_000) maxErr = max(maxErr, abs(out[m] - sin(2 * PI * 1000.0 * m / 48000)))
        assertTrue("max error $maxErr", maxErr < 2e-3)
    }
    @Test fun chunkedEqualsOneShot() {
        val x = sine(700.0, 22050, 22050)
        val a = SincResampler(22050, 48000, 1).let { it.process(x, 0, x.size) }
        val r = SincResampler(22050, 48000, 1); var b = FloatArray(0)
        var p = 0; val sizes = intArrayOf(1, 7, 100, 1013, 3000)
        var k = 0; while (p < x.size) { val c = min(sizes[k++ % sizes.size], x.size - p); b += r.process(x, p, c); p += c }
        assertEquals(a.size, b.size)
        for (i in a.indices) assertEquals(a[i], b[i], 1e-6f)
    }
    @Test fun stereoChannelsStayIndependent() {
        val l = sine(500.0, 32000, 8000); val interleaved = FloatArray(16000) { if (it % 2 == 0) l[it / 2] else 0f }
        val out = SincResampler(32000, 48000, 2).process(interleaved, 0, 8000)
        for (i in 1 until out.size step 2) assertEquals(0f, out[i], 1e-9f)
        assertTrue(out.indices.step(2).any { abs(out[it]) > 0.5f })
    }
    @Test fun sameRateIsPassThrough() {
        val x = floatArrayOf(0.1f, -0.2f, 0.3f)
        assertArrayEquals(x, SincResampler(48000, 48000, 1).process(x, 0, 3), 0f)
    }
    @Test fun aliasingAbove24kHzIsRejectedWhenDownsampling() {
        val out = SincResampler(48000, 32000, 1).let { it.process(sine(20000.0, 48000, 48000), 0, 48000) }
        var e = 0.0; for (i in 3000 until out.size - 100) e += out[i] * out[i]
        assertTrue(sqrt(e / (out.size - 3100)) < 0.02)
    }
    // Media3's pipeline asks for the end-of-stream tail on every drain poll; a non-empty repeat never lets the drain finish.
    @Test fun flushReturnsTheTailOnlyOnce() {
        val r = SincResampler(44100, 48000, 2)
        r.process(FloatArray(882), 0, 441)
        assertTrue(r.flush().isNotEmpty())
        assertEquals(0, r.flush().size)
    }
}
