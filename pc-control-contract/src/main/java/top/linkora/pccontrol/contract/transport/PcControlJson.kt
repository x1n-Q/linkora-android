package top.linkora.pccontrol.contract.transport

/**
 * A very small, allocation-conscious JSON writer.
 *
 * The read-only endpoints emit JSON inside the sealed envelope so the PC
 * companion can use its standard library. Writing JSON needs no third-party
 * dependency; nothing in this module parses JSON, because requests use the
 * `pct/1` key/value grammar instead.
 */
object PcControlJson {
    fun obj(vararg entries: Pair<String, String>): String = buildString {
        append('{')
        entries.forEachIndexed { index, (key, raw) ->
            if (index > 0) append(',')
            appendString(key)
            append(':')
            append(raw)
        }
        append('}')
    }

    fun array(values: List<String>): String = buildString {
        append('[')
        values.forEachIndexed { index, value ->
            if (index > 0) append(',')
            append(value)
        }
        append(']')
    }

    fun string(value: String): String =
        StringBuilder(value.length + 2).also { it.appendString(value) }.toString()

    fun num(value: Long): String = value.toString()

    fun nullableNum(value: Long?): String = value?.toString() ?: "null"

    fun bool(value: Boolean): String = if (value) "true" else "false"

    fun nullableBool(value: Boolean?): String = value?.let(::bool) ?: "null"

    fun nullable(value: String?): String = if (value == null) "null" else string(value)

    private fun StringBuilder.appendString(value: String) {
        append('"')
        value.forEach { character ->
            when {
                character == '"' -> append("\\\"")
                character == '\\' -> append("\\\\")
                character == '\n' -> append("\\n")
                character == '\r' -> append("\\r")
                character == '\t' -> append("\\t")
                character < ' ' -> append("\\u").append(character.code.toString(16).padStart(4, '0'))
                else -> append(character)
            }
        }
        append('"')
    }
}
