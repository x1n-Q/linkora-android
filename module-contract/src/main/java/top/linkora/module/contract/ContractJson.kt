package top.linkora.module.contract

/**
 * Lightweight, zero-dependency JSON parser and writer for Linkora modular
 * contracts. Works identically on Android and plain JVM unit tests without
 * depending on Android's org.json runtime stubs.
 */
object ContractJson {
    const val MAX_DEPTH = 32

    fun parseObject(raw: String, maxChars: Int = LinkoraModularContract.MAX_PAYLOAD_CHARS): Map<String, Any?> {
        if (raw.length > maxChars) {
            throw LinkoraModuleFormatException("JSON payload exceeds $maxChars characters.")
        }
        val parser = Parser(raw)
        val value = parser.parseValue(0)
        parser.skipWhitespace()
        if (!parser.isEnd()) {
            throw LinkoraModuleFormatException("Unexpected trailing characters in JSON.")
        }
        @Suppress("UNCHECKED_CAST")
        return value as? Map<String, Any?>
            ?: throw LinkoraModuleFormatException("Expected JSON object at root.")
    }

    fun stringify(value: Any?, maxChars: Int = LinkoraModularContract.MAX_PAYLOAD_CHARS): String {
        val sb = StringBuilder()
        writeValue(sb, value, 0)
        if (sb.length > maxChars) {
            throw LinkoraModuleFormatException("Encoded JSON payload exceeds $maxChars characters.")
        }
        return sb.toString()
    }

    private fun writeValue(sb: StringBuilder, value: Any?, depth: Int) {
        if (depth > MAX_DEPTH) throw LinkoraModuleFormatException("JSON nesting exceeds maximum depth.")
        when (value) {
            null -> sb.append("null")
            is Boolean -> sb.append(if (value) "true" else "false")
            is Int, is Long -> sb.append(value.toString())
            is Double -> {
                if (value.isNaN() || value.isInfinite()) {
                    throw LinkoraModuleFormatException("Non-finite JSON number.")
                }
                sb.append(value.toString())
            }
            is Number -> sb.append(value.toString())
            is String -> writeString(sb, value)
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                value.forEach { (k, v) ->
                    val key = k as? String
                        ?: throw LinkoraModuleFormatException("JSON object keys must be strings.")
                    if (!first) sb.append(',')
                    first = false
                    writeString(sb, key)
                    sb.append(':')
                    writeValue(sb, v, depth + 1)
                }
                sb.append('}')
            }
            is Iterable<*> -> {
                sb.append('[')
                var first = true
                value.forEach { item ->
                    if (!first) sb.append(',')
                    first = false
                    writeValue(sb, item, depth + 1)
                }
                sb.append(']')
            }
            else -> throw LinkoraModuleFormatException("Unsupported JSON value type: ${value::class.java.simpleName}")
        }
    }

    private fun writeString(sb: StringBuilder, text: String) {
        sb.append('"')
        for (ch in text) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        sb.append("\\u")
                        sb.append(ch.code.toString(16).padStart(4, '0'))
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        sb.append('"')
    }

    private class Parser(private val src: String) {
        private var pos = 0

        fun isEnd(): Boolean = pos >= src.length

        fun skipWhitespace() {
            while (pos < src.length && src[pos] in charArrayOf(' ', '\t', '\r', '\n')) {
                pos++
            }
        }

        fun parseValue(depth: Int): Any? {
            if (depth > MAX_DEPTH) throw LinkoraModuleFormatException("JSON nesting exceeds maximum depth.")
            skipWhitespace()
            if (isEnd()) throw LinkoraModuleFormatException("Unexpected end of JSON input.")
            return when (val ch = src[pos]) {
                '{' -> parseObject(depth + 1)
                '[' -> parseArray(depth + 1)
                '"' -> parseString()
                't' -> parseLiteral("true", true)
                'f' -> parseLiteral("false", false)
                'n' -> parseLiteral("null", null)
                '-', in '0'..'9' -> parseNumber()
                else -> throw LinkoraModuleFormatException("Unexpected character '$ch' at index $pos.")
            }
        }

        private fun parseObject(depth: Int): Map<String, Any?> {
            pos++ // '{'
            skipWhitespace()
            val map = linkedMapOf<String, Any?>()
            if (!isEnd() && src[pos] == '}') {
                pos++
                return map
            }
            while (true) {
                skipWhitespace()
                if (isEnd() || src[pos] != '"') {
                    throw LinkoraModuleFormatException("Expected object key string at index $pos.")
                }
                val key = parseString()
                skipWhitespace()
                if (isEnd() || src[pos] != ':') {
                    throw LinkoraModuleFormatException("Expected ':' after key '$key' at index $pos.")
                }
                pos++
                map[key] = parseValue(depth)
                skipWhitespace()
                if (isEnd()) throw LinkoraModuleFormatException("Unterminated JSON object.")
                when (src[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> throw LinkoraModuleFormatException("Expected ',' or '}' at index $pos.")
                }
            }
        }

        private fun parseArray(depth: Int): List<Any?> {
            pos++ // '['
            skipWhitespace()
            val list = mutableListOf<Any?>()
            if (!isEnd() && src[pos] == ']') {
                pos++
                return list
            }
            while (true) {
                list.add(parseValue(depth))
                skipWhitespace()
                if (isEnd()) throw LinkoraModuleFormatException("Unterminated JSON array.")
                when (src[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> throw LinkoraModuleFormatException("Expected ',' or ']' at index $pos.")
                }
            }
        }

        private fun parseString(): String {
            pos++ // opening '"'
            val sb = StringBuilder()
            while (pos < src.length) {
                val ch = src[pos++]
                when {
                    ch == '"' -> return sb.toString()
                    ch == '\\' -> {
                        if (pos >= src.length) throw LinkoraModuleFormatException("Unterminated escape sequence.")
                        when (val esc = src[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > src.length) {
                                    throw LinkoraModuleFormatException("Incomplete unicode escape.")
                                }
                                val hex = src.substring(pos, pos + 4)
                                val code = hex.toIntOrNull(16)
                                    ?: throw LinkoraModuleFormatException("Invalid unicode escape: \\u$hex")
                                sb.append(code.toChar())
                                pos += 4
                            }
                            else -> throw LinkoraModuleFormatException("Invalid escape character: \\$esc")
                        }
                    }
                    ch.code < 0x20 -> throw LinkoraModuleFormatException("Unescaped control character in JSON string.")
                    else -> sb.append(ch)
                }
            }
            throw LinkoraModuleFormatException("Unterminated JSON string.")
        }

        private fun parseLiteral(literal: String, value: Any?): Any? {
            if (!src.startsWith(literal, pos)) {
                throw LinkoraModuleFormatException("Expected '$literal' at index $pos.")
            }
            pos += literal.length
            return value
        }

        private fun parseNumber(): Number {
            val start = pos
            if (src[pos] == '-') pos++
            if (pos >= src.length) throw LinkoraModuleFormatException("Invalid JSON number.")
            if (src[pos] == '0') {
                pos++
            } else if (src[pos] in '1'..'9') {
                while (pos < src.length && src[pos] in '0'..'9') pos++
            } else {
                throw LinkoraModuleFormatException("Invalid JSON number at index $pos.")
            }
            var isFloat = false
            if (pos < src.length && src[pos] == '.') {
                isFloat = true
                pos++
                if (pos >= src.length || src[pos] !in '0'..'9') {
                    throw LinkoraModuleFormatException("Invalid fractional JSON number.")
                }
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
                isFloat = true
                pos++
                if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
                if (pos >= src.length || src[pos] !in '0'..'9') {
                    throw LinkoraModuleFormatException("Invalid exponent in JSON number.")
                }
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            val token = src.substring(start, pos)
            return if (isFloat) {
                token.toDoubleOrNull() ?: throw LinkoraModuleFormatException("Invalid double: $token")
            } else {
                token.toLongOrNull() ?: throw LinkoraModuleFormatException("Invalid integer: $token")
            }
        }
    }
}

internal fun Map<String, Any?>.reqString(key: String): String =
    (this[key] as? String)?.takeIf(String::isNotBlank)
        ?: throw LinkoraModuleFormatException("Missing or blank required string field '$key'.")

internal fun Map<String, Any?>.optString(key: String): String? =
    this[key] as? String

internal fun Map<String, Any?>.optBoolean(key: String, default: Boolean = false): Boolean =
    (this[key] as? Boolean) ?: default

internal fun Map<String, Any?>.optInt(key: String): Int? =
    (this[key] as? Number)?.toInt()

internal fun Map<String, Any?>.optLong(key: String): Long? =
    (this[key] as? Number)?.toLong()

@Suppress("UNCHECKED_CAST")
internal fun Map<String, Any?>.optObject(key: String): Map<String, Any?>? =
    this[key] as? Map<String, Any?>

@Suppress("UNCHECKED_CAST")
internal fun Map<String, Any?>.optList(key: String): List<Any?> =
    (this[key] as? List<Any?>).orEmpty()

internal fun Map<String, Any?>.optStringList(key: String): List<String> =
    optList(key).map { item ->
        item as? String ?: throw LinkoraModuleFormatException("Field '$key' must contain only strings.")
    }

internal fun Map<String, Any?>.optStringMap(key: String): Map<String, String> {
    val obj = optObject(key) ?: return emptyMap()
    val result = linkedMapOf<String, String>()
    obj.forEach { (k, v) ->
        if (v != null) result[k] = v.toString()
    }
    return result
}
