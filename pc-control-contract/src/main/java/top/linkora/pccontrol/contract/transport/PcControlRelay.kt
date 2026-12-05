package top.linkora.pccontrol.contract.transport

import top.linkora.pccontrol.contract.PcControlFormatException

/**
 * Envelope used between the headless extension and the main app.
 *
 * The extension owns the LAN socket but no secrets: it hands each request to
 * the broker over the signature-protected Binder link and returns whatever the
 * broker produced. Bodies are base64url so a 12 KiB payload stays inside one
 * Binder transaction without escaping blow-ups.
 */
object PcControlRelay {
    const val HEADER = "pct/relay/1"
    const val MAX_CHARS = 393_216

    private val codec = PcControlEnvelopeCodec(HEADER, MAX_CHARS)

    data class Request(
        val method: String,
        val path: String,
        val limit: String?,
        val envelope: String,
        val body: String,
        val remoteLabel: String,
        val source: String? = null,
    )

    data class ListenerState(
        val state: String,
        val address: String,
        val reason: String,
    )

    fun encodeRequest(request: Request): String = codec.encode(
        buildMap {
            put("kind", "request")
            put("method", request.method)
            put("path", request.path)
            request.limit?.let { put("limit", it) }
            request.source?.let { put("source", it) }
            put("envelope", encodeBlob(request.envelope))
            if (request.body.isNotEmpty()) put("body", encodeBlob(request.body))
            put("remote", request.remoteLabel)
        },
    )

    fun decodeRequest(payload: String): Request {
        val fields = codec.decode(payload)
        if (fields["kind"] != "request") throw PcControlFormatException("Not a relay request.")
        return Request(
            method = fields.requireString("method"),
            path = fields.requireString("path"),
            limit = fields["limit"],
            envelope = decodeBlob(fields.requireString("envelope")),
            body = fields["body"]?.let(::decodeBlob).orEmpty(),
            remoteLabel = fields.requireString("remote"),
            source = fields["source"],
        )
    }

    fun encodeResponse(status: Int, body: String): String = codec.encode(
        buildMap {
            put("kind", "response")
            put("status", status.toString())
            put("body", encodeBlob(body))
        },
    )

    fun decodeResponse(payload: String): Pair<Int, String> {
        val fields = codec.decode(payload)
        if (fields["kind"] != "response") throw PcControlFormatException("Not a relay response.")
        val status = fields.requireString("status").toIntOrNull()
            ?: throw PcControlFormatException("Malformed relay status.")
        return status to decodeBlob(fields.requireString("body"))
    }

    fun encodeListenerState(state: ListenerState): String = codec.encode(
        mapOf(
            "kind" to "state",
            "state" to state.state,
            "address" to state.address,
            "reason" to state.reason,
        ),
    )

    fun decodeListenerState(payload: String): ListenerState {
        val fields = codec.decode(payload)
        if (fields["kind"] != "state") throw PcControlFormatException("Not a listener state.")
        return ListenerState(
            state = fields.requireString("state"),
            address = fields.requireString("address"),
            reason = fields.requireString("reason"),
        )
    }

    private fun encodeBlob(value: String): String =
        PcControlCrypto.base64(value.toByteArray(Charsets.UTF_8))

    private fun decodeBlob(value: String): String =
        String(PcControlCrypto.fromBase64(value), Charsets.UTF_8)
}
