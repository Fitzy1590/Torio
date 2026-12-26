package com.fitzy.torio.audio.dsp

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer

/**
 * DeepFilterNet3 voice isolation on 48 kHz float PCM (put [Resample48kProcessor] before it). Output lags input by
 * about 40-70 ms. If the native library or models fail to load, or the format is wrong, audio passes through untouched.
 */
class NeuralVoiceIsolatorProcessor(private val ctx: Context, private val blockFrames: Int = 4) : BaseAudioProcessor() {
    private var iso: NativeVoiceIsolator? = null
    private var ch = 0
    private var inBuf = FloatArray(0); private var outBuf = FloatArray(0)

    private fun asset(n: String) = ctx.assets.open("dfn3/$n.onnx").use { it.readBytes() }

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT || inputAudioFormat.sampleRate != 48_000 || inputAudioFormat.channelCount !in 1..2) return AudioFormat.NOT_SET
        ch = inputAudioFormat.channelCount
        iso?.close()
        iso = runCatching { NativeVoiceIsolator.create(asset("enc"), asset("erb_dec"), asset("df_dec"), ch, blockFrames) }.getOrNull()
        PureVoiceState.isolatorProbe = { iso?.let { "running, latency ${it.latencySamples} samples, ${"%.2f".format(it.msPerHop)} ms per 10 ms hop" } ?: "failed to load (audio unprocessed)" }
        return if (iso != null) inputAudioFormat else AudioFormat.NOT_SET
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val n = inputBuffer.remaining() / 4; val frames = n / ch
        if (n == 0) return                                        // must not replace an unread end-of-stream tail
        if (inBuf.size < n) inBuf = FloatArray(n)
        inputBuffer.asFloatBuffer().get(inBuf, 0, n); inputBuffer.position(inputBuffer.limit())
        val cap = frames + 4096
        if (outBuf.size < cap * ch) outBuf = FloatArray(cap * ch)
        val w = iso!!.process(inBuf, 0, frames, outBuf, 0, cap)
        if (w < 0) { emit(inBuf, frames); return }                 // engine error: pass this block through
        emit(outBuf, w)
    }

    override fun onQueueEndOfStream() {
        val cap = 8192
        if (outBuf.size < cap * ch) outBuf = FloatArray(cap * ch)
        val w = iso?.flush(outBuf, 0, cap) ?: 0
        if (w <= 0) return
        timber.log.Timber.tag("Dsp").i("neural end-of-stream tail=$w frames")
        emit(outBuf, w)
    }

    override fun onFlush() { timber.log.Timber.tag("Dsp").i("neural flush"); iso?.reset() }
    override fun onReset() { iso?.close(); iso = null }

    private fun emit(a: FloatArray, frames: Int) {
        val b = replaceOutputBuffer(frames * ch * 4)
        b.asFloatBuffer().put(a, 0, frames * ch); b.position(frames * ch * 4); b.flip()
    }
}
