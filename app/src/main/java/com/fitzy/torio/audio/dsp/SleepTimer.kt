package com.fitzy.torio.audio.dsp

import kotlin.math.sqrt

/** Sleep timer maths: full volume until the last [fadeMs], then a linear fade to silence. */
class SleepTimer(val durationMs: Long, private val fadeMs: Long = 60_000, private var deadlineMs: Long) {
    fun remainingMs(nowMs: Long) = (deadlineMs - nowMs).coerceAtLeast(0)
    fun gain(nowMs: Long): Float = (remainingMs(nowMs).toFloat() / fadeMs).coerceIn(0f, 1f)
    fun done(nowMs: Long) = remainingMs(nowMs) == 0L
    /** Shake: start the full duration again. */
    fun reset(nowMs: Long) { deadlineMs = nowMs + durationMs }
}

/** Detects a shake from raw accelerometer samples (m/s^2): strength above gravity, debounced. */
class ShakeDetector(private val thresholdMs2: Float = 15f, private val debounceMs: Long = 1_000) {
    private var last = Long.MIN_VALUE
    fun onSample(x: Float, y: Float, z: Float, nowMs: Long): Boolean {
        val mag = sqrt(x * x + y * y + z * z)
        if (mag < thresholdMs2 || (last != Long.MIN_VALUE && nowMs - last < debounceMs)) return false
        last = nowMs; return true
    }
}
