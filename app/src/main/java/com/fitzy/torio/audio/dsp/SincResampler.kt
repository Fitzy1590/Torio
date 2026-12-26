package com.fitzy.torio.audio.dsp

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Streaming windowed-sinc resampler (Blackman window, 16 zero crossings per side) for interleaved float audio.
 * Output sample m sits at input time m * inRate / outRate, so there is no phase offset; it lags input by [HALF] samples.
 * Pure Kotlin.
 */
class SincResampler(private val inRate: Int, private val outRate: Int, private val channels: Int) {
    companion object { const val HALF = 16; private const val PHASES = 512 }

    private val step = inRate.toDouble() / outRate
    private val fc = min(1.0, outRate.toDouble() / inRate) * 0.97          // low-pass at the lower Nyquist
    // table[p][j]: weight of input sample (floor(pos) + j - HALF + 1) when frac(pos) = p / PHASES
    private val table = Array(PHASES + 1) { p ->
        val frac = p.toDouble() / PHASES
        DoubleArray(2 * HALF) { j -> val d = (j - HALF + 1) - frac; kernel(d) }
    }
    private var hist = FloatArray(0)      // input samples kept (interleaved), starting at absolute index `base`
    private var base = 0L
    private var pos = 0.0                  // absolute input position of the next output sample

    private fun kernel(d: Double): Double {
        val a = abs(d); if (a >= HALF) return 0.0
        val x = PI * fc * d
        val sinc = if (abs(d) < 1e-9) fc else sin(x) / (PI * d)
        val w = 0.42 + 0.5 * cos(PI * d / HALF) + 0.08 * cos(2 * PI * d / HALF)
        return sinc * w
    }
    private fun abs(v: Double) = if (v < 0) -v else v

    /** Feeds [frames] interleaved frames; returns the resampled interleaved samples produced so far. */
    fun process(input: FloatArray, inOff: Int, frames: Int): FloatArray {
        if (inRate == outRate) return input.copyOfRange(inOff, inOff + frames * channels)
        hist = hist + input.copyOfRange(inOff, inOff + frames * channels)
        val have = base + hist.size / channels
        var out = FloatArray((((have - pos) / step).toInt().coerceAtLeast(0) + 2) * channels); var n = 0
        while (pos.toLong() + HALF < have) {
            val i0 = pos.toLong(); val ph = (pos - i0) * PHASES; val p0 = ph.toInt(); val t = ph - p0
            val w0 = table[p0]; val w1 = table[min(p0 + 1, PHASES)]
            for (c in 0 until channels) {
                var acc = 0.0
                for (j in 0 until 2 * HALF) {
                    val idx = i0 + j - HALF + 1 - base
                    if (idx < 0) continue                      // before the stream start: silence
                    acc += hist[(idx * channels).toInt() + c] * (w0[j] + (w1[j] - w0[j]) * t)
                }
                if (n == out.size) out = out.copyOf(n * 2 + channels)
                out[n++] = acc.toFloat()
            }
            pos += step
        }
        val keepFrom = max(base, pos.toLong() - HALF + 1)      // drop samples no future output can need
        val drop = ((keepFrom - base) * channels).toInt()
        if (drop > 0) { hist = hist.copyOfRange(drop, hist.size); base = keepFrom }
        return if (n == out.size) out else out.copyOf(n)
    }

    /** Pads with silence so the last real samples come out. */
    fun flush(): FloatArray = if (inRate == outRate || hist.isEmpty()) FloatArray(0) else process(FloatArray(HALF * channels), 0, HALF).also { reset() }

    fun reset() { hist = FloatArray(0); base = 0; pos = 0.0 }
}
