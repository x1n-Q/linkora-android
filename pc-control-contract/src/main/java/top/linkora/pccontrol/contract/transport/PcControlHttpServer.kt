package top.linkora.pccontrol.contract.transport

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean

import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket

/** An HTTP request that survived the transport's size and shape limits. */
data class PcControlHttpRequest(
    val method: String,
    val path: String,
    val query: Map<String, String>,
    val headers: Map<String, String>,
    val body: String,
    val remoteAddress: String,
)

/** A bounded transport response or a dashboard asset bundled in the signed APK. */
data class PcControlHttpResponse(
    val status: Int,
    val body: ByteArray,
    val contentType: String = "application/x-pc-control",
    val bundledAsset: Boolean = false,
)

fun interface PcControlHttpHandler {
    fun handle(request: PcControlHttpRequest): PcControlHttpResponse
}

/**
 * A deliberately small HTTP/1.1 server: one request per connection, bounded
 * request/response bodies, bounded head size and a hard socket timeout.
 *
 * When [sslContext] is provided, the server binds an [SSLServerSocket] limited
 * to TLS 1.3 and TLS 1.2 and completes the TLS handshake before reading any
 * HTTP bytes, rejecting plaintext HTTP connections immediately.
 */
class PcControlHttpServer(
    private val handler: PcControlHttpHandler,
    private val port: Int = PcControlTransport.DEFAULT_PORT,
    private val maxConnections: Int = PcControlTransport.MAX_CONCURRENT_CONNECTIONS,
    private val sslContext: SSLContext? = null,
) {
    private val running = AtomicBoolean(false)
    private val permits = Semaphore(maxConnections)
    private val workers = Executors.newFixedThreadPool(maxConnections.coerceAtLeast(2)) { runnable ->
        Thread(runnable, "pc-control-http").apply { isDaemon = true }
    }
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null

    @Volatile
    var boundAddress: InetAddress? = null
        private set

    @Volatile
    var boundPort: Int = -1
        private set

    val isRunning: Boolean get() = running.get()

    val isTlsEnabled: Boolean get() = sslContext != null

    class BindException(message: String) : IOException(message)

    /** Binds to exactly [address] and starts accepting. Returns false if it is not a LAN address. */
    fun start(address: InetAddress): Boolean {
        if (running.get()) return true
        if (!PcControlLanAddress.isAcceptableBindAddress(address)) {
            throw BindException("Refusing to bind a non-LAN address.")
        }
        val socket = try {
            val created = if (sslContext != null) {
                (sslContext.serverSocketFactory.createServerSocket() as SSLServerSocket).apply {
                    val modern = supportedProtocols.filter { it == "TLSv1.3" || it == "TLSv1.2" }
                    if (modern.isEmpty()) {
                        close()
                        throw BindException("Neither TLS 1.3 nor TLS 1.2 is supported on this device.")
                    }
                    enabledProtocols = modern.toTypedArray()
                }
            } else {
                ServerSocket()
            }
            created.also {
                it.reuseAddress = true
                it.bind(InetSocketAddress(address, port), maxConnections)
            }
        } catch (error: IOException) {
            throw BindException("Could not listen on the LAN address: ${error.message}")
        }
        serverSocket = socket
        boundAddress = address
        boundPort = socket.localPort
        running.set(true)
        acceptThread = Thread({ acceptLoop(socket) }, "pc-control-accept").apply {
            isDaemon = true
            start()
        }
        return true
    }

    fun stop() {
        running.set(false)
        try {
            serverSocket?.close()
        } catch (_: IOException) {
        }
        serverSocket = null
        boundAddress = null
        boundPort = -1
        acceptThread?.join(1_000)
        acceptThread = null
        workers.shutdownNow()
    }

    private fun acceptLoop(socket: ServerSocket) {
        while (running.get()) {
            val client = try {
                socket.accept()
            } catch (_: IOException) {
                break
            }
            if (!permits.tryAcquire()) {
                // Over the connection budget: drop without reading anything.
                client.closeQuietly()
                continue
            }
            workers.execute {
                try {
                    serve(client)
                } finally {
                    permits.release()
                    client.closeQuietly()
                }
            }
        }
    }

    private fun serve(client: Socket) {
        try {
            client.soTimeout = PcControlTransport.SOCKET_TIMEOUT_MS
            client.tcpNoDelay = true
            if (client is SSLSocket) {
                // Reject plaintext HTTP before parsing any request bytes.
                client.startHandshake()
            }
            val request = try {
                PcControlHttp.parse(client)
            } catch (_: PcControlHttp.RequestRejected) {
                write(client, rejection(PcControlTransportErrors.PAYLOAD_TOO_LARGE, 413))
                return
            }
            val response = try {
                handler.handle(request)
            } catch (_: Exception) {
                rejection(PcControlTransportErrors.INTERNAL, 500)
            }
            write(client, response)
        } catch (_: IOException) {
            // Timeouts, resets, and failed TLS handshakes (including plaintext HTTP attempts) close quietly.
        }
    }

    private fun rejection(error: String, status: Int): PcControlHttpResponse {
        val body = PcControlEnvelopeCodec(PcControlTransport.ENVELOPE_HEADER).encode(
            mapOf("kind" to "error", "error" to error, "status" to status.toString()),
        )
        return PcControlHttpResponse(status, body.toByteArray(Charsets.UTF_8))
    }

    private fun write(client: Socket, response: PcControlHttpResponse) {
        val responseLimit = if (response.bundledAsset) {
            PcControlTransport.MAX_BUNDLED_ASSET_BYTES
        } else {
            PcControlTransport.MAX_RESPONSE_BYTES
        }
        val oversized = response.body.size > responseLimit
        val body = if (oversized) {
            rejection(PcControlTransportErrors.PAYLOAD_TOO_LARGE, 413).body
        } else {
            response.body
        }
        val status = if (oversized) 413 else response.status
        val head = buildString {
            append("HTTP/1.1 ").append(status).append(' ').append(PcControlHttp.reason(status)).append("\r\n")
            append("Content-Type: ").append(response.contentType).append("\r\n")
            append("Content-Length: ").append(body.size).append("\r\n")
            append("Cache-Control: no-store\r\n")
            if (isTlsEnabled) {
                append("Strict-Transport-Security: max-age=31536000\r\n")
            }
            append("X-Linkora-Transport: pct/1\r\n")
            append("Connection: close\r\n\r\n")
        }
        client.getOutputStream().apply {
            write(head.toByteArray(Charsets.ISO_8859_1))
            write(body)
            flush()
        }
    }

    private fun Socket.closeQuietly() {
        try {
            close()
        } catch (_: IOException) {
        }
    }
}

/** Parsing rules shared by the listener and its tests. */
object PcControlHttp {
    class RequestRejected(message: String) : Exception(message)

    fun parse(client: Socket): PcControlHttpRequest =
        parse(
            input = BufferedInputStream(client.getInputStream()),
            remoteAddress = client.inetAddress?.hostAddress ?: "unknown",
        )

    fun parse(input: java.io.InputStream, remoteAddress: String): PcControlHttpRequest {
        val stream = if (input is BufferedInputStream) input else BufferedInputStream(input)
        val head = readHead(stream)
        val text = String(head, Charsets.ISO_8859_1)
        val lines = text.split("\r\n").filter { it.isNotEmpty() }
        if (lines.isEmpty()) throw RequestRejected("Empty request.")
        val parts = lines.first().split(' ')
        if (parts.size != 3) throw RequestRejected("Malformed request line.")
        val method = parts[0].uppercase()
        val target = parts[1]
        val version = parts[2]
        if (version != "HTTP/1.1" && version != "HTTP/1.0") throw RequestRejected("Unsupported HTTP version.")
        if (method != "GET" && method != "POST") throw RequestRejected("Unsupported method.")
        if (target.length > PcControlTransport.MAX_PATH_CHARS + PcControlTransport.MAX_QUERY_CHARS) {
            throw RequestRejected("Request target is too long.")
        }
        val questionMark = target.indexOf('?')
        val path = if (questionMark >= 0) target.substring(0, questionMark) else target
        val queryText = if (questionMark >= 0) target.substring(questionMark + 1) else ""
        if (!path.startsWith("/") || path.contains("..")) throw RequestRejected("Malformed path.")
        val query = parseQuery(queryText)
        var contentLength = 0
        var hasEncoding = false
        val headers = LinkedHashMap<String, String>()
        for (line in lines.drop(1)) {
            val separator = line.indexOf(':')
            if (separator <= 0) throw RequestRejected("Malformed header.")
            val name = line.substring(0, separator).trim().lowercase()
            val value = line.substring(separator + 1).trim()
            if (headers.size < 32) headers[name] = value
            when (name) {
                "content-length" -> {
                    contentLength = value.toIntOrNull() ?: throw RequestRejected("Malformed content length.")
                    if (contentLength < 0 || contentLength > PcControlTransport.MAX_BODY_BYTES) {
                        throw RequestRejected("Request body exceeds the size limit.")
                    }
                }
                "transfer-encoding" -> hasEncoding = true
                "x-linkora-request" -> {
                    if (value.length > PcControlTransport.MAX_RESPONSE_BYTES) {
                        throw RequestRejected("Request header value is too long.")
                    }
                }
            }
        }
        if (hasEncoding) throw RequestRejected("Chunked bodies are not accepted.")
        if (method == "GET" && contentLength != 0) throw RequestRejected("GET must not carry a body.")
        val bodyBytes = ByteArray(contentLength)
        var read = 0
        while (read < contentLength) {
            val count = stream.read(bodyBytes, read, contentLength - read)
            if (count < 0) throw RequestRejected("Connection closed mid-body.")
            read += count
        }
        return PcControlHttpRequest(
            method = method,
            path = path,
            query = query,
            headers = headers,
            body = String(bodyBytes, Charsets.UTF_8),
            remoteAddress = remoteAddress,
        )
    }

    fun parseQuery(text: String): Map<String, String> {
        if (text.isEmpty()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        text.split('&').forEach { pair ->
            if (pair.isEmpty()) return@forEach
            val separator = pair.indexOf('=')
            val key = if (separator >= 0) pair.substring(0, separator) else pair
            val value = if (separator >= 0) pair.substring(separator + 1) else ""
            when (key) {
                "limit" -> if (value.isNotEmpty() && value.length <= 4 && value.all { it.isDigit() }) {
                    result[key] = value
                }
                "source" -> if (value.length in 1..24 && value.all { it.isLetterOrDigit() || it == '-' || it == '_' }) {
                    result[key] = value.lowercase()
                }
            }
        }
        return result
    }

    private fun readHead(input: BufferedInputStream): ByteArray {
        val buffer = ByteArrayOutputStream(512)
        var matched = 0
        val terminator = byteArrayOf('\r'.code.toByte(), '\n'.code.toByte(), '\r'.code.toByte(), '\n'.code.toByte())
        while (buffer.size() < PcControlTransport.MAX_HEADER_BYTES) {
            val next = input.read()
            if (next < 0) throw RequestRejected("Connection closed before the request head.")
            buffer.write(next)
            matched = if (next.toByte() == terminator[matched]) matched + 1 else if (next.toByte() == terminator[0]) 1 else 0
            if (matched == terminator.size) return buffer.toByteArray()
        }
        throw RequestRejected("Request head exceeds the size limit.")
    }

    fun reason(status: Int): String = when (status) {
        200 -> "OK"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        403 -> "Forbidden"
        404 -> "Not Found"
        405 -> "Method Not Allowed"
        409 -> "Conflict"
        413 -> "Payload Too Large"
        429 -> "Too Many Requests"
        503 -> "Service Unavailable"
        else -> "Internal Server Error"
    }
}
