package top.linkora.pccontrol.contract

/** Raised when a pcc/1 payload cannot be decoded or is missing required fields. */
class PcControlFormatException(message: String) : Exception(message)

/** Decoded view of a pcc/1 payload with typed, strict field accessors. */
class PcControlFields internal constructor(private val values: Map<String, String>) {
    operator fun get(key: String): String? = values[key]

    fun requireString(key: String): String =
        values[key] ?: throw PcControlFormatException("Missing field \"$key\".")

    fun requireInt(key: String): Int =
        requireString(key).toIntOrNull()
            ?: throw PcControlFormatException("Field \"$key\" is not an integer.")

    fun optionalInt(key: String): Int? {
        val raw = values[key] ?: return null
        return raw.toIntOrNull()
            ?: throw PcControlFormatException("Field \"$key\" is not an integer.")
    }

    fun requireBoolean(key: String): Boolean =
        when (val raw = requireString(key)) {
            "true" -> true
            "false" -> false
            else -> throw PcControlFormatException("Field \"$key\" is not a boolean.")
        }

    /** Fields that the current decoder does not know, kept for forward compatibility. */
    fun extras(known: Set<String>): Map<String, String> = values.filterKeys { it !in known }
}

/**
 * Deterministic, versioned payload format shared by the broker and the
 * extension.
 *
 * ```
 * pcc/1
 * key=value
 * other=value
 * ```
 *
 * Values escape `\`, `\n`, `\r` and `=` so a payload is a single printable
 * string. Unknown fields are preserved by [PcControlFields.extras] rather than
 * rejected, which makes additive protocol changes safe in both directions.
 */
object PcControlWire {
    const val HEADER = PcControlContract.WIRE_HEADER

    private val KEY_PATTERN = Regex("[A-Za-z][A-Za-z0-9]*(?:[._-][A-Za-z0-9]+)*")

    fun encode(fields: Map<String, String>): String {
        val payload = buildString {
            append(HEADER)
            fields.forEach { (key, value) ->
                require(KEY_PATTERN.matches(key)) { "Invalid payload field name." }
                append('\n').append(key).append('=').append(escape(value))
            }
        }
        require(payload.length <= PcControlContract.MAX_PAYLOAD_CHARS) {
            "Payload exceeds the protocol size limit."
        }
        return payload
    }

    fun decode(payload: String): PcControlFields {
        if (payload.length > PcControlContract.MAX_PAYLOAD_CHARS) {
            throw PcControlFormatException("Payload exceeds the protocol size limit.")
        }
        if (payload.contains('\r')) {
            throw PcControlFormatException("Payload contains a raw carriage return.")
        }
        val lines = payload.split('\n')
        if (lines.firstOrNull() != HEADER) {
            throw PcControlFormatException("Unsupported wire format.")
        }
        val values = LinkedHashMap<String, String>(lines.size - 1)
        for (index in 1 until lines.size) {
            val line = lines[index]
            if (line.isEmpty()) {
                if (index == lines.lastIndex) continue
                throw PcControlFormatException("Payload contains an empty field.")
            }
            val separator = line.indexOf('=')
            if (separator <= 0) {
                throw PcControlFormatException("Payload field is malformed.")
            }
            val key = line.substring(0, separator)
            if (!KEY_PATTERN.matches(key)) {
                throw PcControlFormatException("Payload field name is invalid.")
            }
            if (values.containsKey(key)) {
                throw PcControlFormatException("Payload contains duplicate field \"$key\".")
            }
            values[key] = unescape(line.substring(separator + 1))
        }
        return PcControlFields(values)
    }

    private fun escape(value: String): String = buildString(value.length) {
        value.forEach { character ->
            when (character) {
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '=' -> append("\\=")
                else -> append(character)
            }
        }
    }

    private fun unescape(value: String): String {
        val result = StringBuilder(value.length)
        var index = 0
        while (index < value.length) {
            val character = value[index]
            if (character != '\\') {
                result.append(character)
                index += 1
                continue
            }
            if (index + 1 >= value.length) {
                throw PcControlFormatException("Payload contains a dangling escape.")
            }
            when (value[index + 1]) {
                '\\' -> result.append('\\')
                'n' -> result.append('\n')
                'r' -> result.append('\r')
                '=' -> result.append('=')
                else -> throw PcControlFormatException("Payload contains an unsupported escape.")
            }
            index += 2
        }
        return result.toString()
    }
}
