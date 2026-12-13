package com.fitzy.torio.audio.dsp

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import java.util.Random
import kotlin.math.roundToInt

/**
 * Media3 1.5.1 skips custom processors when the sink outputs float, and Sonic (speed) and silence skipping need 16-bit.
 * So the studio chain runs on the 16-bit path: [ToFloatProcessor] first, float DSP, then [ToInt16DitherProcessor] last.
 */
class ToFloatProcessor : BaseAudioProcessor() {
    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            PureVoiceState.status.value = "Inactive: decoder output is not 16-bit PCM (encoding ${inputAudioFormat.encoding}), audio is unprocessed"
            return AudioFormat.NOT_SET
        }
        PureVoiceState.status.value = "Active: ${inputAudioFormat.sampleRate / 1000.0} kHz, ${inputAudioFormat.channelCount} ch in"
        return AudioFormat(inputAudioFormat.sampleRate, inputAudioFormat.channelCount, C.ENCODING_PCM_FLOAT)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val out = replaceOutputBuffer(inputBuffer.remaining() * 2)
        while (inputBuffer.remaining() >= 2) out.putFloat(inputBuffer.getShort() / 32768f)
        out.flip()
    }

    override fun onReset() { PureVoiceState.status.value = "Waiting for playback" }
}

/** Float to 16-bit with TPDF dither (+-1 LSB triangular) and clamping. */
class ToInt16DitherProcessor : BaseAudioProcessor() {
    private val rnd = Random(1)

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat =
        if (inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) AudioFormat.NOT_SET
        else AudioFormat(inputAudioFormat.sampleRate, inputAudioFormat.channelCount, C.ENCODING_PCM_16BIT)

    override fun queueInput(inputBuffer: ByteBuffer) {
        val out = replaceOutputBuffer(inputBuffer.remaining() / 2)
        while (inputBuffer.remaining() >= 4) out.putShort(quantize(inputBuffer.getFloat(), rnd.nextFloat() - rnd.nextFloat()))
        out.flip()
    }

    companion object {
        /** [tpdf] is a triangular value in (-1, 1) LSB. */
        fun quantize(x: Float, tpdf: Float): Short = (x * 32767f + tpdf).roundToInt().coerceIn(-32768, 32767).toShort()
    }
}
