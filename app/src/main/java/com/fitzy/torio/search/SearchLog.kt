package com.fitzy.torio.search

import com.fitzy.torio.diagnostics.Redactor
import com.fitzy.torio.net.SourceResult

/** Search and add-to-library log lines. [sink] is null while diagnostic logging is off, so nothing is built or kept. */
object SearchLog {
    private const val BODY_CAP = 2048
    private val accountId = Regex("""("auth_id"\s*:\s*)"[^"]*"""")

    @Volatile var sink: ((String) -> Unit)? = null

    fun log(line: () -> String) { sink?.invoke(line()) }

    /** Runs one provider call and records its result count or error, and how long it took. */
    fun <T> timed(name: String, count: (T) -> Int, block: () -> T): T {
        val start = System.currentTimeMillis()
        return try {
            block().also { r -> log { "$name: ${count(r)} results in ${System.currentTimeMillis() - start} ms" } }
        } catch (e: Exception) {
            log { "$name: error after ${System.currentTimeMillis() - start} ms: ${e.javaClass.simpleName}: ${e.message}" }
            throw e
        }
    }

    /** Redacts before cutting, so a cut can never leave half a hash behind. */
    fun body(raw: String): String = Redactor.redact(raw.replace(accountId, "$1\"[REDACTED]\"")).take(BODY_CAP)

    fun row(r: SourceResult, score: Int) =
        "score=$score ${r.provider} cached=${r.cached} ${r.codec} ${r.bitrateKbps}kbps ${r.sizeBytes shr 20}MB seeds=${r.seeders} | ${r.title}"
}
