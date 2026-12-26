package com.fitzy.torio.audio.dsp

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer

/**
 * Media3 processor: runs [StudioVoiceChain] per channel on 32-bit float PCM, then (Earbud profile, stereo) mid/side widening,
 * then a linear crossfade against the latency-aligned dry signal so [PureVoiceState.enabled] switches without a click,
 * then a lookahead [PeakLimiter] (ceiling -1 dBFS). Optional [LoudnessLeveler] gain is applied to the processed path only.
 * Any other input format passes through unchanged. Needs float input: put [ToFloatProcessor] before it and [ToInt16DitherProcessor] after it.
 */
class StudioAudioDSPChain : BaseAudioProcessor() {
    private var chains: Array<StudioVoiceChain> = emptyArray()
    private var dry: Array<FloatArray> = emptyArray(); private var di = 0
    private var w = FloatArray(0); private var d = FloatArray(0); private var x = FloatArray(0)   // one frame each, reused per block
    private var limiter: PeakLimiter? = null
    private var leveler: LoudnessLeveler? = null
    private var wet = 1f; private var width = 1.0; private var wetStep = 0f; private var widthStep = 0.0

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) return AudioFormat.NOT_SET
        val sr = inputAudioFormat.sampleRate
        chains = Array(inputAudioFormat.channelCount) { StudioVoiceChain(sr) }
        dry = Array(chains.size) { FloatArray(chains[0].latencySamples.coerceAtLeast(1)) }; di = 0
        limiter = PeakLimiter(sr, chains.size)
        w = FloatArray(chains.size); d = FloatArray(chains.size); x = FloatArray(chains.size)
        leveler = LoudnessLeveler(sr, chains.size).also { l -> leveler?.let { old -> if (old.estimateLufs > -70.0) l.seed(old) } }
        wet = if (PureVoiceState.enabled.value) 1f else 0f
        wetStep = 1f / (0.03f * sr); widthStep = WIDE / (0.05 * sr)
        PureVoiceState.badge.value = "32-Bit Float DSP | ${if (sr % 1000 == 0) sr / 1000 else "%.1f".format(sr / 1000.0)}kHz"
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val out = replaceOutputBuffer(inputBuffer.remaining())
        val ch = chains.size
        val target = if (PureVoiceState.enabled.value) 1f else 0f
        val earbud = PureVoiceState.profile == OutputProfile.EARBUD
        for (c in chains) { c.speaker = !earbud; c.exciterOn = PureVoiceState.exciter }
        val wTarget = if (earbud) 1.0 + WIDE else 1.0
        val lv = leveler!!; val lim = limiter!!
        if (PureVoiceState.levelerReset) { PureVoiceState.levelerReset = false; lv.reset() }
        val leveling = PureVoiceState.leveling
        while (inputBuffer.remaining() >= 4 * ch) {
            wet += (target - wet).coerceIn(-wetStep, wetStep)
            width += (wTarget - width).coerceIn(-widthStep, widthStep)
            for (c in 0 until ch) x[c] = inputBuffer.getFloat()
            val g = if (leveling) lv.process(x) else 1f
            for (c in 0 until ch) { w[c] = chains[c].process(x[c] * g); d[c] = dry[c][di]; dry[c][di] = x[c] }
            di = (di + 1) % dry[0].size
            if (ch == 2) { val m = (w[0] + w[1]) / 2; val s = (w[0] - w[1]) / 2 * width.toFloat(); w[0] = m + s; w[1] = m - s }
            for (c in 0 until ch) w[c] = w[c] * wet + d[c] * (1 - wet)
            lim.process(w)
            for (c in 0 until ch) out.putFloat(w[c])
        }
        out.flip()
    }

    override fun onFlush() { timber.log.Timber.tag("Dsp").i("studio flush (state kept)") }

    override fun onReset() { chains = emptyArray(); dry = emptyArray(); limiter = null; PureVoiceState.badge.value = null }

    private companion object { const val WIDE = 0.3 }   // side gain 1.0 -> 1.3 (+2.3 dB); mono input has no side so it is unchanged
}
