package com.fitzy.torio.audio.seek

import kotlin.math.abs

/** Remembers where the listener was before big seeks so one tap can go back. Newest first out, oldest dropped past [maxEntries]. */
class UndoJumpController(private val maxEntries: Int = 50, private val minJumpMs: Long = 5_000) {
    private val stack = ArrayDeque<Long>()
    val size get() = stack.size
    val canUndo get() = stack.isNotEmpty()

    /** Call for user-driven seeks only. Returns true if the jump was recorded (pill should show). */
    fun onSeek(fromMs: Long, toMs: Long): Boolean {
        if (abs(toMs - fromMs) < minJumpMs) return false
        if (stack.size == maxEntries) stack.removeFirst()
        stack.addLast(fromMs)
        return true
    }

    /** Position to return to, or null if nothing to undo. */
    fun undo(): Long? = stack.removeLastOrNull()
}
