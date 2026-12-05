package top.linkora.module.contract

object LinkoraModuleContract {
    const val DISCOVERY_ACTION = "top.linkora.module.BIND"
    const val PROTOCOL_VERSION = 1
    const val HOST_API_VERSION = 1
    const val WIRE_HEADER = "linkora-module/1"
    const val MAX_PAYLOAD_CHARS = 32 * 1024
    const val MAX_CAPABILITIES = 64

    const val META_ID = "top.linkora.module.ID"
    const val META_NAME = "top.linkora.module.NAME"
    const val META_KIND = "top.linkora.module.KIND"
    const val META_VERSION = "top.linkora.module.VERSION"
    const val META_HOST_API_MIN = "top.linkora.module.HOST_API_MIN"
    const val META_HOST_API_MAX = "top.linkora.module.HOST_API_MAX"
    const val META_CAPABILITIES = "top.linkora.module.CAPABILITIES"
    const val META_OPTIONAL = "top.linkora.module.OPTIONAL"
}

/**
 * Experimental v2 boundary used only by the modular-platform proof of concept.
 * Runtime and extension discovery are separate; capability names remain
 * provider-defined data instead of a host enum.
 */
object LinkoraPlatformContract {
    const val PROTOCOL_VERSION = 2
    const val RUNTIME_DISCOVERY_ACTION = "top.linkora.runtime.v2.BIND"
    const val EXTENSION_DISCOVERY_ACTION = "top.linkora.extension.v2.BIND"

    const val META_ID = "top.linkora.provider.ID"
    const val META_NAME = "top.linkora.provider.NAME"
    const val META_VERSION = "top.linkora.provider.VERSION"
    const val META_PROTOCOL_MIN = "top.linkora.provider.PROTOCOL_MIN"
    const val META_PROTOCOL_MAX = "top.linkora.provider.PROTOCOL_MAX"
    const val META_PROVIDES = "top.linkora.provider.PROVIDES"
    const val META_REQUIRES = "top.linkora.provider.REQUIRES"
    const val META_OPEN_ACTION = "top.linkora.provider.OPEN_ACTION"
    const val META_SUMMARY = "top.linkora.provider.SUMMARY"
}

object LinkoraModuleCapabilities {
    const val PROJECTS_READ = "projects.read"
    const val PROJECTS_WRITE = "projects.write"
    const val RUNTIME_STATUS = "runtime.status"
    const val RUNTIME_CONTROL = "runtime.control"
    const val DATABASE_CONTROL = "database.control"
    const val NETWORK_PUBLISH = "network.publish"
    const val NETWORK_HOSTNAME_PROVISION = "network.hostname.provision"
    const val NETWORK_TUNNEL_CONTROL = "network.tunnel.control"
    const val PANEL_SERVE = "panel.serve"
    const val FILES_EDIT = "files.edit"
    const val AGENT_CONTROL = "agent.control"
}

enum class LinkoraModuleKind(val wireValue: String) {
    Runtime("runtime"),
    Extension("extension"),
    Connector("connector"),
    Panel("panel");

    companion object {
        fun fromWire(value: String): LinkoraModuleKind =
            entries.firstOrNull { it.wireValue == value }
                ?: throw LinkoraModuleFormatException("Unknown module kind.")
    }
}

data class LinkoraModuleDescriptor(
    val id: String,
    val name: String,
    val kind: LinkoraModuleKind,
    val version: String,
    val minimumHostApi: Int,
    val maximumHostApi: Int,
    val capabilities: Set<String>,
    val optional: Boolean = true,
) {
    init {
        require(ID_PATTERN.matches(id)) { "Invalid module ID." }
        require(name.isNotBlank() && name.length <= 80) { "Invalid module name." }
        require(VERSION_PATTERN.matches(version)) { "Invalid module version." }
        require(minimumHostApi >= 1 && maximumHostApi >= minimumHostApi) {
            "Invalid host API range."
        }
        require(capabilities.size <= LinkoraModuleContract.MAX_CAPABILITIES) {
            "Too many module capabilities."
        }
        require(capabilities.all(CAPABILITY_PATTERN::matches)) {
            "Invalid module capability."
        }
    }

    fun supportsHost(api: Int = LinkoraModuleContract.HOST_API_VERSION): Boolean =
        api in minimumHostApi..maximumHostApi

    companion object {
        private val ID_PATTERN = Regex("[a-z][a-z0-9]*(?:[.-][a-z0-9]+)+")
        private val VERSION_PATTERN = Regex("[A-Za-z0-9][A-Za-z0-9._+-]{0,63}")
        private val CAPABILITY_PATTERN = Regex("[a-z][a-z0-9]*(?:[.-][a-z0-9]+)+")
    }
}

class LinkoraModuleFormatException(message: String) : Exception(message)

object LinkoraModuleWire {
    private val KEY_PATTERN = Regex("[A-Za-z][A-Za-z0-9]*(?:[._-][A-Za-z0-9]+)*")

    fun encodeDescriptor(descriptor: LinkoraModuleDescriptor): String = encode(
        linkedMapOf(
            "id" to descriptor.id,
            "name" to descriptor.name,
            "kind" to descriptor.kind.wireValue,
            "version" to descriptor.version,
            "hostApi.min" to descriptor.minimumHostApi.toString(),
            "hostApi.max" to descriptor.maximumHostApi.toString(),
            "optional" to descriptor.optional.toString(),
            "capabilities" to descriptor.capabilities.sorted().joinToString(","),
        ),
    )

    fun decodeDescriptor(payload: String): LinkoraModuleDescriptor {
        val fields = decode(payload)
        val minimum = fields["hostApi.min"]?.toIntOrNull()
            ?: throw LinkoraModuleFormatException("Invalid minimum host API.")
        val maximum = fields["hostApi.max"]?.toIntOrNull()
            ?: throw LinkoraModuleFormatException("Invalid maximum host API.")
        val optional = when (fields["optional"]) {
            "true" -> true
            "false" -> false
            else -> throw LinkoraModuleFormatException("Invalid optional flag.")
        }
        return try {
            LinkoraModuleDescriptor(
                id = fields.required("id"),
                name = fields.required("name"),
                kind = LinkoraModuleKind.fromWire(fields.required("kind")),
                version = fields.required("version"),
                minimumHostApi = minimum,
                maximumHostApi = maximum,
                capabilities = fields["capabilities"]
                    .orEmpty()
                    .split(',')
                    .filter(String::isNotBlank)
                    .toSet(),
                optional = optional,
            )
        } catch (error: IllegalArgumentException) {
            throw LinkoraModuleFormatException(error.message ?: "Invalid module descriptor.")
        }
    }

    fun encode(fields: Map<String, String>): String {
        val payload = buildString {
            append(LinkoraModuleContract.WIRE_HEADER)
            fields.forEach { (key, value) ->
                require(KEY_PATTERN.matches(key)) { "Invalid module field name." }
                append('\n').append(key).append('=').append(escape(value))
            }
        }
        require(payload.length <= LinkoraModuleContract.MAX_PAYLOAD_CHARS) {
            "Module payload is too large."
        }
        return payload
    }

    fun decode(payload: String): Map<String, String> {
        if (payload.length > LinkoraModuleContract.MAX_PAYLOAD_CHARS) {
            throw LinkoraModuleFormatException("Module payload is too large.")
        }
        if (payload.contains('\r')) {
            throw LinkoraModuleFormatException("Module payload contains a carriage return.")
        }
        val lines = payload.split('\n')
        if (lines.firstOrNull() != LinkoraModuleContract.WIRE_HEADER) {
            throw LinkoraModuleFormatException("Unsupported module wire format.")
        }
        val fields = linkedMapOf<String, String>()
        lines.drop(1).filter(String::isNotEmpty).forEach { line ->
            val separator = line.indexOf('=')
            if (separator <= 0) throw LinkoraModuleFormatException("Malformed module field.")
            val key = line.substring(0, separator)
            if (!KEY_PATTERN.matches(key) || fields.containsKey(key)) {
                throw LinkoraModuleFormatException("Invalid or duplicate module field.")
            }
            fields[key] = unescape(line.substring(separator + 1))
        }
        return fields
    }

    private fun Map<String, String>.required(key: String): String =
        this[key] ?: throw LinkoraModuleFormatException("Missing module field: $key")

    private fun escape(value: String): String = buildString(value.length) {
        value.forEach { character ->
            when (character) {
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '=' -> append("\\=")
                else -> append(character)
            }
        }
    }

    private fun unescape(value: String): String {
        val result = StringBuilder(value.length)
        var index = 0
        while (index < value.length) {
            if (value[index] != '\\') {
                result.append(value[index++])
                continue
            }
            if (index + 1 >= value.length) {
                throw LinkoraModuleFormatException("Dangling module escape.")
            }
            when (value[index + 1]) {
                '\\' -> result.append('\\')
                'n' -> result.append('\n')
                '=' -> result.append('=')
                else -> throw LinkoraModuleFormatException("Unsupported module escape.")
            }
            index += 2
        }
        return result.toString()
    }
}
