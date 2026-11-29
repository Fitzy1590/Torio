package com.fitzy.torio.audio.dsp

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer

/** Media3 processor: runs [StudioVoiceChain] per channel on 32-bit float PCM. Any other input format passes through unchanged. */
class StudioAudioDSPChain : BaseAudioProcessor() {
    private var chains: Array<StudioVoiceChain> = emptyArray()

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) return AudioFormat.NOT_SET
        chains = Array(inputAudioFormat.channelCount) { StudioVoiceChain(inputAudioFormat.sampleRate) }
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val out = replaceOutputBuffer(inputBuffer.remaining())
        val ch = chains.size
        var i = 0
        while (inputBuffer.remaining() >= 4) {
            out.putFloat(chains[i % ch].process(inputBuffer.getFloat())); i++
        }
        out.flip()
    }

    override fun onReset() { chains = emptyArray() }
}
