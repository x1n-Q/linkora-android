package top.linkora.pccontrol.contract.transport

/**
 * Redaction applied to everything that leaves the phone.
 *
 * The transport never returns environment values, credentials, tunnel tokens,
 * database content or arbitrary files. Log lines are additionally scrubbed for
 * secret-looking material and truncated before they are sealed for the PC.
 */
object PcControlRedaction {
    private val secretPatterns = listOf(
        Regex("(?i)\\bbearer\\s+[A-Za-z0-9._~+/=-]{8,}"),
        Regex("(?i)\\bauthorization\\s*:\\s*\\S+(?:\\s+\\S+)?"),
        Regex("(?i)\"(?:password|passwd|pwd|secret|token|api[_-]?key|access[_-]?key)\"\\s*:\\s*\"[^\"]*\""),
        Regex("(?i)\\b(password|passwd|pwd)\\s*[=:]\\s*\\S+"),
        Regex("(?i)\\b(secret|token|api[_-]?key|access[_-]?key)\\s*[=:]\\s*\\S+"),
        Regex("(?i)--token\\s+\\S+"),
        Regex("(?i)-----BEGIN [A-Z ]*PRIVATE KEY-----"),
        Regex("(?i)\\b(?:mysql|jdbc:[a-z0-9:]+)://[^\\s\"']+"),
        Regex("(?i)\\bcloudflared?[^\\s]*token[^\\s]*"),
    )
    private val longToken = Regex("[A-Za-z0-9_+/=-]{40,}")

    /** Applies every known rule and bounds the line length. */
    fun logLine(input: String, maxChars: Int = PcControlTransport.MAX_LOG_LINE_CHARS): String {
        var line = input.replace('\r', ' ').replace('\n', ' ').trim()
        secretPatterns.forEach { pattern ->
            line = pattern.replace(line, "[redacted]")
        }
        line = longToken.replace(line, "[redacted]")
        return if (line.length > maxChars) line.take(maxChars - 1) + "…" else line
    }

    /** Generic single-line scrub used for runtime messages. */
    fun message(input: String, maxChars: Int = 200): String {
        var text = input.replace('\r', ' ').replace('\n', ' ').trim()
        secretPatterns.forEach { pattern ->
            text = pattern.replace(text, "[redacted]")
        }
        return if (text.length > maxChars) text.take(maxChars - 1) + "…" else text
    }

    /** Keeps the last lines only, newest last, and bounds the total count. */
    fun tail(lines: List<String>, maxLines: Int = PcControlTransport.MAX_LOG_LINES): List<String> {
        if (lines.isEmpty()) return emptyList()
        val slice = if (lines.size > maxLines) lines.subList(lines.size - maxLines, lines.size) else lines
        return slice.map { logLine(it) }
    }
}
