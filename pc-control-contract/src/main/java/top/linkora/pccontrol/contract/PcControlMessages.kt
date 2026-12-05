package top.linkora.pccontrol.contract

/** Stable error codes carried in handshake and capability responses. */
object PcControlErrorCodes {
    const val UNAUTHORIZED_CALLER = "unauthorized_caller"
    const val INCOMPATIBLE_PROTOCOL = "incompatible_protocol"
    const val REJECTED_REQUEST = "rejected_request"
    const val MALFORMED_PAYLOAD = "malformed_payload"
    const val UNAVAILABLE = "unavailable"
    const val APPROVAL_REQUIRED = "approval_required"
}

data class PcControlError(val code: String, val message: String)

/** Short-lived credential issued only after the user enables PC Control. */
data class PcControlSession(
    val token: String,
    val expiresAtEpochMs: Long,
) {
    init {
        require(token.isNotBlank()) { "Session token must not be blank." }
        require(expiresAtEpochMs > 0L) { "Session expiry must be positive." }
    }
}

/** A capability the broker advertises to the extension, with whether it is granted right now. */
data class PcControlCapability(
    val id: String,
    val protocolVersion: Int,
    val granted: Boolean,
) {
    init {
        require(id.isNotBlank()) { "Capability id must not be blank." }
        require(protocolVersion >= 1) { "Capability protocol must be positive." }
    }
}

/** Information the extension sends in the hello request. */
data class PcControlClientInfo(
    val protocolVersion: Int,
    val clientPackage: String,
    val clientVersion: String,
    val extras: Map<String, String> = emptyMap(),
) {
    fun encode(): String {
        require(extras.keys.none { it in KNOWN_KEYS }) { "Extras must not shadow known fields." }
        return PcControlWire.encode(
            linkedMapOf(
                KEY_PROTOCOL to protocolVersion.toString(),
                KEY_CLIENT_PACKAGE to clientPackage,
                KEY_CLIENT_VERSION to clientVersion,
            ).apply { putAll(extras) },
        )
    }

    companion object {
        private const val KEY_PROTOCOL = "protocol"
        private const val KEY_CLIENT_PACKAGE = "clientPackage"
        private const val KEY_CLIENT_VERSION = "clientVersion"
        private val KNOWN_KEYS = setOf(KEY_PROTOCOL, KEY_CLIENT_PACKAGE, KEY_CLIENT_VERSION)

        fun decode(payload: String): PcControlClientInfo {
            val fields = PcControlWire.decode(payload)
            return PcControlClientInfo(
                protocolVersion = fields.requireInt(KEY_PROTOCOL),
                clientPackage = fields.requireString(KEY_CLIENT_PACKAGE),
                clientVersion = fields.requireString(KEY_CLIENT_VERSION),
                extras = fields.extras(KNOWN_KEYS),
            )
        }
    }
}

enum class PcControlHandshakeState(val wireValue: String) {
    CONNECTED("connected"),
    INCOMPATIBLE("incompatible"),
    REJECTED("rejected"),
    ;

    companion object {
        fun fromWire(value: String): PcControlHandshakeState =
            entries.firstOrNull { it.wireValue == value }
                ?: throw PcControlFormatException("Unknown handshake state.")
    }
}

/** Result of the versioned hello handshake. */
data class PcControlHelloResponse(
    val state: PcControlHandshakeState,
    val brokerProtocol: Int,
    val negotiatedProtocol: Int,
    val minimumProtocol: Int,
    val maximumProtocol: Int,
    val brokerPackage: String,
    val brokerVersion: String,
    val capabilities: List<PcControlCapability> = emptyList(),
    val session: PcControlSession? = null,
    val error: PcControlError? = null,
    val extras: Map<String, String> = emptyMap(),
) {
    fun encode(): String {
        val fields = linkedMapOf(
            KEY_STATE to state.wireValue,
            KEY_BROKER_PROTOCOL to brokerProtocol.toString(),
            KEY_NEGOTIATED_PROTOCOL to negotiatedProtocol.toString(),
            KEY_MINIMUM_PROTOCOL to minimumProtocol.toString(),
            KEY_MAXIMUM_PROTOCOL to maximumProtocol.toString(),
            KEY_BROKER_PACKAGE to brokerPackage,
            KEY_BROKER_VERSION to brokerVersion,
        )
        error?.let {
            fields[KEY_ERROR_CODE] = it.code
            fields[KEY_ERROR_MESSAGE] = it.message
        }
        session?.let {
            fields[KEY_SESSION_TOKEN] = it.token
            fields[KEY_SESSION_EXPIRES_AT] = it.expiresAtEpochMs.toString()
        }
        CapabilityCodec.write(fields, capabilities)
        val known = KNOWN_KEYS + CapabilityCodec.keysFor(capabilities.size)
        require(extras.keys.none { it in known }) { "Extras must not shadow known fields." }
        fields.putAll(extras)
        return PcControlWire.encode(fields)
    }

    companion object {
        private const val KEY_STATE = "state"
        private const val KEY_BROKER_PROTOCOL = "brokerProtocol"
        private const val KEY_NEGOTIATED_PROTOCOL = "negotiatedProtocol"
        private const val KEY_MINIMUM_PROTOCOL = "minimumProtocol"
        private const val KEY_MAXIMUM_PROTOCOL = "maximumProtocol"
        private const val KEY_BROKER_PACKAGE = "brokerPackage"
        private const val KEY_BROKER_VERSION = "brokerVersion"
        private const val KEY_ERROR_CODE = "errorCode"
        private const val KEY_ERROR_MESSAGE = "errorMessage"
        private const val KEY_SESSION_TOKEN = "sessionToken"
        private const val KEY_SESSION_EXPIRES_AT = "sessionExpiresAt"
        private val KNOWN_KEYS = setOf(
            KEY_STATE,
            KEY_BROKER_PROTOCOL,
            KEY_NEGOTIATED_PROTOCOL,
            KEY_MINIMUM_PROTOCOL,
            KEY_MAXIMUM_PROTOCOL,
            KEY_BROKER_PACKAGE,
            KEY_BROKER_VERSION,
            KEY_ERROR_CODE,
            KEY_ERROR_MESSAGE,
            KEY_SESSION_TOKEN,
            KEY_SESSION_EXPIRES_AT,
        )

        fun decode(payload: String): PcControlHelloResponse {
            val fields = PcControlWire.decode(payload)
            val capabilities = CapabilityCodec.read(fields)
            val errorCode = fields[KEY_ERROR_CODE]
            val sessionToken = fields[KEY_SESSION_TOKEN]
            val sessionExpiry = fields[KEY_SESSION_EXPIRES_AT]
            if ((sessionToken == null) != (sessionExpiry == null)) {
                throw PcControlFormatException("Session fields must be supplied together.")
            }
            return PcControlHelloResponse(
                state = PcControlHandshakeState.fromWire(fields.requireString(KEY_STATE)),
                brokerProtocol = fields.requireInt(KEY_BROKER_PROTOCOL),
                negotiatedProtocol = fields.requireInt(KEY_NEGOTIATED_PROTOCOL),
                minimumProtocol = fields.requireInt(KEY_MINIMUM_PROTOCOL),
                maximumProtocol = fields.requireInt(KEY_MAXIMUM_PROTOCOL),
                brokerPackage = fields.requireString(KEY_BROKER_PACKAGE),
                brokerVersion = fields.requireString(KEY_BROKER_VERSION),
                capabilities = capabilities,
                session = sessionToken?.let {
                    PcControlSession(
                        token = it,
                        expiresAtEpochMs = sessionExpiry?.toLongOrNull()
                            ?: throw PcControlFormatException("Session expiry is invalid."),
                    )
                },
                error = errorCode?.let {
                    PcControlError(it, fields[KEY_ERROR_MESSAGE].orEmpty())
                },
                extras = fields.extras(KNOWN_KEYS + CapabilityCodec.keysFor(capabilities.size)),
            )
        }
    }
}

/** Response of the broker's `capabilities()` call. */
data class PcControlCapabilities(
    val protocolVersion: Int,
    val capabilities: List<PcControlCapability> = emptyList(),
    val extras: Map<String, String> = emptyMap(),
) {
    fun encode(): String {
        val fields = linkedMapOf(KEY_PROTOCOL to protocolVersion.toString())
        CapabilityCodec.write(fields, capabilities)
        require(extras.keys.none { it in KEY_PROTOCOL || it in CapabilityCodec.keysFor(capabilities.size) }) {
            "Extras must not shadow known fields."
        }
        fields.putAll(extras)
        return PcControlWire.encode(fields)
    }

    companion object {
        private const val KEY_PROTOCOL = "protocol"

        fun decode(payload: String): PcControlCapabilities {
            val fields = PcControlWire.decode(payload)
            val capabilities = CapabilityCodec.read(fields)
            return PcControlCapabilities(
                protocolVersion = fields.requireInt(KEY_PROTOCOL),
                capabilities = capabilities,
                extras = fields.extras(setOf(KEY_PROTOCOL) + CapabilityCodec.keysFor(capabilities.size)),
            )
        }
    }
}

private object CapabilityCodec {
    private const val COUNT = "capabilities.count"
    private const val MAX_CAPABILITIES = 64

    fun keysFor(count: Int): Set<String> = buildSet {
        add(COUNT)
        for (index in 0 until count) {
            add(indexKey(index, "id"))
            add(indexKey(index, "protocol"))
            add(indexKey(index, "granted"))
        }
    }

    fun write(target: MutableMap<String, String>, capabilities: List<PcControlCapability>) {
        require(capabilities.size <= MAX_CAPABILITIES) { "Too many capabilities." }
        target[COUNT] = capabilities.size.toString()
        capabilities.forEachIndexed { index, capability ->
            target[indexKey(index, "id")] = capability.id
            target[indexKey(index, "protocol")] = capability.protocolVersion.toString()
            target[indexKey(index, "granted")] = capability.granted.toString()
        }
    }

    fun read(fields: PcControlFields): List<PcControlCapability> {
        val count = fields.optionalInt(COUNT) ?: 0
        if (count < 0 || count > MAX_CAPABILITIES) {
            throw PcControlFormatException("Capability count is out of range.")
        }
        return (0 until count).map { index ->
            PcControlCapability(
                id = fields.requireString(indexKey(index, "id")),
                protocolVersion = fields.requireInt(indexKey(index, "protocol")),
                granted = fields.requireBoolean(indexKey(index, "granted")),
            )
        }
    }

    private fun indexKey(index: Int, name: String) = "capabilities.$index.$name"
}
