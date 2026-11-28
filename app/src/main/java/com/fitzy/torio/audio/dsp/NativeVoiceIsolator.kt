package com.fitzy.torio.audio.dsp

/** JNI wrapper for the C++ DeepFilterNet3 engine (`voice_isolation_jni.cpp`). 48 kHz interleaved float, 1-2 channels. */
class NativeVoiceIsolator private constructor(private var handle: Long) {
    val latencySamples: Int get() = nativeLatency(handle)
    /** Mean ONNX Runtime time per 10 ms hop of audio. Real-time needs this well under 10. */
    val msPerHop: Double get() = nativeMsPerHop(handle)

    /** Returns frames written to [out] (delayed output), or -1 on error. */
    fun process(input: FloatArray, inOff: Int, frames: Int, out: FloatArray, outOff: Int, outCapFrames: Int): Int =
        nativeProcess(handle, input, inOff, frames, out, outOff, outCapFrames)
    fun flush(out: FloatArray, outOff: Int, outCapFrames: Int): Int = nativeFlush(handle, out, outOff, outCapFrames)
    fun reset() = nativeReset(handle)
    fun close() { if (handle != 0L) { nativeDestroy(handle); handle = 0L } }

    private external fun nativeProcess(h: Long, i: FloatArray, io: Int, f: Int, o: FloatArray, oo: Int, oc: Int): Int
    private external fun nativeFlush(h: Long, o: FloatArray, oo: Int, oc: Int): Int
    private external fun nativeReset(h: Long)
    private external fun nativeMsPerHop(h: Long): Double
    private external fun nativeLatency(h: Long): Int
    private external fun nativeDestroy(h: Long)

    companion object {
        private val loaded: Boolean by lazy { runCatching { System.loadLibrary("torio_dfn") }.isSuccess }
        @JvmStatic private external fun nativeCreate(enc: ByteArray, erb: ByteArray, df: ByteArray, block: Int, threads: Int, channels: Int): Long

        /** Null when the native library or models cannot be loaded (audio then plays unprocessed). */
        fun create(enc: ByteArray, erb: ByteArray, df: ByteArray, channels: Int, blockFrames: Int = 4, threads: Int = 2): NativeVoiceIsolator? {
            if (!loaded) return null
            val h = runCatching { nativeCreate(enc, erb, df, blockFrames, threads, channels) }.getOrDefault(0L)
            return if (h != 0L) NativeVoiceIsolator(h) else null
        }
    }
}
