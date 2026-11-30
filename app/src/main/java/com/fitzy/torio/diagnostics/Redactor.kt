package com.fitzy.torio.diagnostics

/** Pure text scrubber for the diagnostic package. [secrets] are exact values (API keys, ABS token) removed wherever they appear. */
object Redactor {
    private val patterns = listOf(
        Regex("(?i)(authorization:?\\s*bearer\\s+)\\S+") to "$1[REDACTED]",
        Regex("(?i)((?:api[_-]?key|apikey|token|secret|password|cookie|swid|espn_s2)\\s*[=:]\\s*)[^\\s,;&\"']+") to "$1[REDACTED]",
        Regex("(?i)(btih:)[0-9a-z]{32,40}") to "$1[REDACTED]",
        Regex("\\b[0-9a-fA-F]{40}\\b") to "[REDACTED]",                       // torrent info-hash
        Regex("(?i)(tr=)[^&\\s]+") to "$1[REDACTED]",                           // tracker URLs (may hold passkeys)
        Regex("(/data/(?:user/\\d+|data)/[^/\\s]+|/storage/[^\\s]+|/sdcard/[^\\s]*|/mnt/[^\\s]+)") to "[PATH]",
    )

    fun redact(text: String, secrets: List<String> = emptyList()): String {
        var t = text
        for (s in secrets) if (s.length >= 4) t = t.replace(s, "[REDACTED]")
        for ((re, rep) in patterns) t = re.replace(t, rep)
        return t
    }
}
