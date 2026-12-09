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

