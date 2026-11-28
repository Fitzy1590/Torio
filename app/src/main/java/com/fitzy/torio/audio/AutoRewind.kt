package com.fitzy.torio.audio

/** How far to step back on resume, scaled by how long playback was paused. */
object AutoRewind {
    fun rewindMs(pausedMs: Long): Long = when {
        pausedMs < 60_000L -> 2_000L
        pausedMs < 3_600_000L -> 10_000L
        pausedMs < 12 * 3_600_000L -> 20_000L
        else -> 30_000L
    }

    /** Never cross below 0; stay in the current chapter unless already within 2s of its start. */
    fun resumePosition(posMs: Long, pausedMs: Long, chapterStartMs: Long): Long {
        val target = (posMs - rewindMs(pausedMs)).coerceAtLeast(0)
        return if (posMs - chapterStartMs <= 2_000L || target >= chapterStartMs) target else chapterStartMs
    }
}
