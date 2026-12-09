package top.linkora.mobile.valkey

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket

sealed class RespValue {
    data class SimpleString(val value: String) : RespValue()
    data class Error(val message: String) : RespValue()
    data class Integer(val value: Long) : RespValue()
    data class BulkString(val value: String?) : RespValue()
    data class Array(val items: List<RespValue>?) : RespValue()

    fun formatForDisplay(indent: Int = 0): String = when (this) {
        is SimpleString -> value
        is Error -> "(error) $message"
        is Integer -> "(integer) $value"
        is BulkString -> value ?: "(nil)"
        is Array -> {
            if (items == null) "(nil)"
            else if (items.isEmpty()) "(empty array)"
            else items.mapIndexed { idx, item ->
                "${" ".repeat(indent)}${idx + 1}) ${item.formatForDisplay(indent + 3)}"
            }.joinToString("\n")
        }
    }
}

data class ValkeyKeyEntry(
    val key: String,
    val type: String,
    val ttlSeconds: Long,
)

data class ValkeyKeyDetail(
    val key: String,
    val type: String,
    val ttlSeconds: Long,
    val valuePreview: String,
) {
    val value: String
        get() = valuePreview
}

data class ValkeyServerStats(
    val version: String,
    val dbSize: Long,
    val usedMemoryHuman: String,
    val connectedClients: Int,
    val uptimeSeconds: Long,
) {
    val keyCount: Long
        get() = dbSize
}

object ValkeyClient {
    private const val CONNECT_TIMEOUT_MS = 2_000
    private const val READ_TIMEOUT_MS = 3_500
    private const val MAX_PREVIEW_CHARS = 8_192

    private val ALLOWED_COMMANDS = setOf(
        "PING", "ECHO", "DBSIZE", "INFO", "TIME",
        "SCAN", "TYPE", "TTL", "PTTL", "EXISTS", "EXPIRE", "PERSIST", "DEL", "UNLINK", "RENAME",
        "GET", "SET", "SETEX", "SETNX", "MGET", "MSET", "APPEND", "STRLEN", "INCR", "DECR", "INCRBY", "DECRBY",
        "HGET", "HSET", "HMGET", "HGETALL", "HKEYS", "HVALS", "HLEN", "HDEL", "HEXISTS",
        "LPUSH", "RPUSH", "LPOP", "RPOP", "LRANGE", "LLEN", "LINDEX",
        "SADD", "SREM", "SMEMBERS", "SISMEMBER", "SCARD",
        "ZADD", "ZREM", "ZRANGE", "ZSCORE", "ZCARD", "ZRANK",
    )

    fun isAllowedCommand(command: String): Boolean =
        command.trim().uppercase() in ALLOWED_COMMANDS

    fun parseCommandTokens(raw: String): List<String> {
        val tokens = mutableListOf<String>()
        val current = StringBuilder()
        var inSingle = false
        var inDouble = false
        var escaped = false
        var tokenStarted = false

        for (ch in raw) {
            if (escaped) {
                current.append(
                    when (ch) {
                        'n' -> '\n'
                        'r' -> '\r'
                        't' -> '\t'
                        else -> ch
                    },
                )
                escaped = false
                tokenStarted = true
                continue
            }
            when {
                ch == '\\' && !inSingle -> escaped = true
                ch == '\'' && !inDouble -> {
                    inSingle = !inSingle
                    tokenStarted = true
                }
                ch == '"' && !inSingle -> {
                    inDouble = !inDouble
                    tokenStarted = true
                }
                ch.isWhitespace() && !inSingle && !inDouble -> {
                    if (tokenStarted) {
                        tokens += current.toString()
                        current.setLength(0)
                        tokenStarted = false
                    }
                }
                else -> {
                    current.append(ch)
                    tokenStarted = true
                }
            }
        }
        require(!inSingle && !inDouble) { "Unclosed quote in Valkey command." }
        if (tokenStarted) tokens += current.toString()
        return tokens
    }

    fun encodeRespCommand(args: List<String>): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("*${args.size}\r\n".toByteArray(Charsets.UTF_8))
        for (arg in args) {
            val bytes = arg.toByteArray(Charsets.UTF_8)
            out.write("$${bytes.size}\r\n".toByteArray(Charsets.UTF_8))
            out.write(bytes)
            out.write("\r\n".toByteArray(Charsets.UTF_8))
        }
        return out.toByteArray()
    }

    fun readRespValue(input: BufferedInputStream): RespValue {
        val prefix = input.read()
        if (prefix < 0) throw EOFException("Valkey closed the connection.")
        return when (prefix.toChar()) {
            '+' -> RespValue.SimpleString(readLine(input))
            '-' -> RespValue.Error(readLine(input))
            ':' -> RespValue.Integer(readLine(input).toLong())
            '$' -> {
                val len = readLine(input).toInt()
                if (len < 0) {
                    RespValue.BulkString(null)
                } else {
                    val buf = ByteArray(len)
                    var offset = 0
                    while (offset < len) {
                        val read = input.read(buf, offset, len - offset)
                        if (read < 0) throw EOFException("Unexpected end of Valkey bulk response.")
                        offset += read
                    }
                    // Consume trailing CRLF
                    input.read()
                    input.read()
                    RespValue.BulkString(String(buf, Charsets.UTF_8))
                }
            }
            '*' -> {
                val count = readLine(input).toInt()
                if (count < 0) {
                    RespValue.Array(null)
                } else {
                    val list = ArrayList<RespValue>(count)
                    repeat(count) { list += readRespValue(input) }
                    RespValue.Array(list)
                }
            }
            else -> throw IllegalStateException("Unexpected RESP prefix: ${prefix.toChar()}")
        }
    }

    fun ping(credentials: ValkeyCredentials): String = withSession(credentials) { send ->
        when (val reply = send(listOf("PING"))) {
            is RespValue.SimpleString -> reply.value
            is RespValue.BulkString -> reply.value ?: "PONG"
            is RespValue.Error -> error(reply.message)
            else -> reply.formatForDisplay()
        }
    }

    fun stats(credentials: ValkeyCredentials): ValkeyServerStats = withSession(credentials) { send ->
        val dbSize = (send(listOf("DBSIZE")) as? RespValue.Integer)?.value ?: 0L
        val infoRaw = (send(listOf("INFO")) as? RespValue.BulkString)?.value.orEmpty()
        val infoMap = infoRaw.lineSequence()
            .filter { !it.startsWith("#") && ':' in it }
            .associate { line ->
                val idx = line.indexOf(':')
                line.substring(0, idx).trim() to line.substring(idx + 1).trim()
            }
        ValkeyServerStats(
            version = infoMap["valkey_version"] ?: infoMap["redis_version"] ?: ValkeyBinary.VERSION,
            dbSize = dbSize,
            usedMemoryHuman = infoMap["used_memory_human"] ?: "--",
            connectedClients = infoMap["connected_clients"]?.toIntOrNull() ?: 1,
            uptimeSeconds = infoMap["uptime_in_seconds"]?.toLongOrNull() ?: 0L,
        )
    }

    fun scanKeys(
        credentials: ValkeyCredentials,
        pattern: String = "*",
        limit: Int = 100,
    ): List<ValkeyKeyEntry> = withSession(credentials) { send ->
        val safePattern = pattern.trim().ifEmpty { "*" }
        val found = linkedSetOf<String>()
        var cursor = "0"
        var iterations = 0
        while (found.size < limit && iterations < 10) {
            iterations += 1
            val reply = send(listOf("SCAN", cursor, "MATCH", safePattern, "COUNT", limit.toString()))
            val array = (reply as? RespValue.Array)?.items ?: break
            cursor = (array.getOrNull(0) as? RespValue.BulkString)?.value ?: "0"
            val keysArray = (array.getOrNull(1) as? RespValue.Array)?.items.orEmpty()
            for (item in keysArray) {
                val key = (item as? RespValue.BulkString)?.value ?: continue
                found += key
                if (found.size >= limit) break
            }
            if (cursor == "0") break
        }
        found.sorted().map { key ->
            val type = (send(listOf("TYPE", key)) as? RespValue.SimpleString)?.value ?: "unknown"
            val ttl = (send(listOf("TTL", key)) as? RespValue.Integer)?.value ?: -1L
            ValkeyKeyEntry(key = key, type = type, ttlSeconds = ttl)
        }
    }

    fun inspectKey(credentials: ValkeyCredentials, key: String): ValkeyKeyDetail = withSession(credentials) { send ->
        require(key.isNotEmpty()) { "Key name is required." }
        val type = (send(listOf("TYPE", key)) as? RespValue.SimpleString)?.value ?: "none"
        val ttl = (send(listOf("TTL", key)) as? RespValue.Integer)?.value ?: -2L
        val preview = when (type) {
            "string" -> (send(listOf("GET", key)) as? RespValue.BulkString)?.value ?: "(nil)"
            "hash" -> send(listOf("HGETALL", key)).formatForDisplay()
            "list" -> send(listOf("LRANGE", key, "0", "99")).formatForDisplay()
            "set" -> send(listOf("SMEMBERS", key)).formatForDisplay()
            "zset" -> send(listOf("ZRANGE", key, "0", "99", "WITHSCORES")).formatForDisplay()
            "none" -> "(key does not exist)"
            else -> "(type: $type)"
        }
        ValkeyKeyDetail(
            key = key,
            type = type,
            ttlSeconds = ttl,
            valuePreview = preview.take(MAX_PREVIEW_CHARS),
        )
    }

