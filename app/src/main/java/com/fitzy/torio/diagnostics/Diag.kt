package com.fitzy.torio.diagnostics

import timber.log.Timber

/** In-memory circular log. Nothing is planted (zero cost) until [setEnabled] is called with true; turning it off clears the buffer. */
object Diag {
    private const val CAP = 2000
    private val buf = ArrayDeque<String>()
    private val tree = object : Timber.Tree() {
        override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
            val line = "${System.currentTimeMillis()} ${"VDIWEF".getOrElse(priority - 2) { '?' }}/${tag ?: "-"}: $message" + (t?.let { " | ${it.javaClass.simpleName}: ${it.message}" } ?: "")
            synchronized(buf) { if (buf.size >= CAP) buf.removeFirst(); buf.addLast(line) }
        }
    }
    @Volatile var enabled = false; private set

    @Synchronized fun setEnabled(on: Boolean) {
        if (on == enabled) return
        enabled = on
        com.fitzy.torio.search.SearchLog.sink = if (on) { line -> Timber.tag("Search").i(line) } else null
        if (on) Timber.plant(tree) else { Timber.uproot(tree); synchronized(buf) { buf.clear() } }
    }

    fun snapshot(): List<String> = synchronized(buf) { buf.toList() }
}
