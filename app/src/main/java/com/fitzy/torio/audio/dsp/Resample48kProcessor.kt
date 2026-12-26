package com.fitzy.torio.audio.dsp

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer

/** Converts float PCM (1-2 channels) of any sample rate to 48 kHz with [SincResampler]. Other formats pass through. */
class Resample48kProcessor : BaseAudioProcessor() {
    private var rs: SincResampler? = null
    private var ch = 0
    private var scratch = FloatArray(0)

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT || inputAudioFormat.channelCount !in 1..2 || inputAudioFormat.sampleRate == 48_000) return AudioFormat.NOT_SET
        ch = inputAudioFormat.channelCount
        rs = SincResampler(inputAudioFormat.sampleRate, 48_000, ch)
        return AudioFormat(48_000, ch, C.ENCODING_PCM_FLOAT)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val n = inputBuffer.remaining() / 4
        if (n == 0) return                                        // must not replace an unread end-of-stream tail
        if (scratch.size < n) scratch = FloatArray(n)
        inputBuffer.asFloatBuffer().get(scratch, 0, n); inputBuffer.position(inputBuffer.limit())
        emit(rs!!.process(scratch, 0, n / ch))
    }

    override fun onQueueEndOfStream() { rs?.flush()?.takeIf { it.isNotEmpty() }?.let { emit(it) } }   // Media3 calls this repeatedly while draining
    override fun onFlush() { timber.log.Timber.tag("Dsp").i("resample flush"); rs?.reset() }
    override fun onReset() { rs = null }

    private fun emit(out: FloatArray) {
        val b = replaceOutputBuffer(out.size * 4)
        b.asFloatBuffer().put(out); b.position(out.size * 4); b.flip()
    }
}
