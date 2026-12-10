package top.linkora.module.contract

/**
 * Frozen Modular Platform contract constants, verbs, error codes, trust tiers,
 * and Host API capability-to-method mappings.
 *
 * Legacy v2 modules (Python, OpenJDK, PostgreSQL v0.8.x) continue binding on
 * [LinkoraPlatformContract.RUNTIME_DISCOVERY_ACTION] ("top.linkora.runtime.v2.BIND").
 * New generic runtimes bind on [GENERIC_RUNTIME_ACTION] ("top.linkora.runtime.v3.BIND")
 * with [PROTOCOL_VERSION] = 3 so installed v2 modules remain 100% binary compatible.
 */
object LinkoraModularContract {
    const val PROTOCOL_VERSION = 3
    const val HOST_API_PROTOCOL_VERSION = 2
    const val MAX_PAYLOAD_CHARS = 32 * 1024

    // Service intent actions
    const val GENERIC_RUNTIME_ACTION = "top.linkora.runtime.v3.BIND"
    const val GENERIC_EXTENSION_ACTION = "top.linkora.extension.v3.BIND"
    const val HOST_API_ACTION = "top.linkora.host.v2.BIND"

    // Permissions
    const val PERMISSION_MODULE = "top.linkora.permission.MODULE"
    const val PERMISSION_USE_HOST_API = "top.linkora.permission.USE_HOST_API"

    // Descriptor asset filenames inside module APKs
    const val ASSET_RUNTIME_DESCRIPTOR = "linkora-runtime.json"
    const val ASSET_EXTENSION_DESCRIPTOR = "linkora-extension.json"

    // Descriptor schema versions
    const val RUNTIME_SCHEMA_V1 = "linkora-runtime/1"
    const val EXTENSION_SCHEMA_V1 = "linkora-extension/1"

    // Project DocumentsProvider authority suffix (<coreApplicationId>.projects)
    const val PROJECT_PROVIDER_AUTHORITY_SUFFIX = ".projects"

    // Standard Generic Runtime verbs (Core -> Runtime)
    object RuntimeVerbs {
        const val DESCRIBE = "describe"
        const val PREPARE = "prepare"
        const val START = "start"
        const val STOP = "stop"
        const val STATUS = "status"
        const val LOGS = "logs"
        const val INVOKE = "invoke"

        val ALL = setOf(DESCRIBE, PREPARE, START, STOP, STATUS, LOGS, INVOKE)
    }

    // Standard Runtime lifecycle events (Runtime -> Core)
    object RuntimeEvents {
        const val STATE_CHANGED = "state.changed"
        const val PREPARE_PROGRESS = "prepare.progress"
        const val CRASHED = "crashed"

        val ALL = setOf(STATE_CHANGED, PREPARE_PROGRESS, CRASHED)
    }

    // Standard Host API events (Core -> Extension)
    object HostEvents {
        const val PROJECT_CHANGED = "project.changed"
        const val RUNTIME_STATE = "runtime.state"
        const val RUNTIME_CRASHED = "runtime.crashed"
        const val TUNNEL_STATE = "tunnel.state"

        val ALL = setOf(PROJECT_CHANGED, RUNTIME_STATE, RUNTIME_CRASHED, TUNNEL_STATE)
    }
}

enum class LinkoraErrorCode(val wireValue: String) {
    UnsupportedVerb("unsupported_verb"),
    UnsupportedMethod("unsupported_method"),
    CapabilityDenied("capability_denied"),
    InvalidRequest("invalid_request"),
    Busy("busy"),
    RateLimited("rate_limited"),
    NotFound("not_found"),
    RuntimeFailed("runtime_failed"),
    UnauthorizedCaller("unauthorized_caller");

    companion object {
        fun fromWire(value: String): LinkoraErrorCode? =
            entries.firstOrNull { it.wireValue == value }
    }
}

enum class LinkoraTrustTier(val wireValue: String, val label: String) {
    Official("official", "Official"),
    Verified("verified", "Verified"),
    Community("community", "Community"),
    Unlisted("unlisted", "Unlisted (Dev)");

    companion object {
        fun fromWire(value: String): LinkoraTrustTier =
            entries.firstOrNull { it.wireValue.equals(value, ignoreCase = true) } ?: Unlisted
    }
}

enum class LinkoraCapabilityRisk(val wireValue: String, val label: String) {
    Low("low", "Low risk"),
    Medium("medium", "Medium risk"),
    High("high", "High risk"),
}

data class CapabilityMetadata(
    val id: String,
    val risk: LinkoraCapabilityRisk,
    val title: String,
    val description: String,
)

/**
 * Authoritative Host API capability-to-method, stream, and event authorization table.
 * Both Core enforcement and the approval sheet read from this single source of truth.
 */
object LinkoraHostCapabilities {
    val definitions: Map<String, CapabilityMetadata> = linkedMapOf(
        LinkoraModuleCapabilities.PROJECTS_READ to CapabilityMetadata(
            id = LinkoraModuleCapabilities.PROJECTS_READ,
            risk = LinkoraCapabilityRisk.Low,
            title = "Read projects",
            description = "List projects, read project metadata and files, and observe project changes.",
        ),
        LinkoraModuleCapabilities.PROJECTS_WRITE to CapabilityMetadata(
            id = LinkoraModuleCapabilities.PROJECTS_WRITE,
            risk = LinkoraCapabilityRisk.Medium,
            title = "Manage projects",
            description = "Import projects, delete projects, and update project settings.",
        ),
        LinkoraModuleCapabilities.FILES_EDIT to CapabilityMetadata(
            id = LinkoraModuleCapabilities.FILES_EDIT,
            risk = LinkoraCapabilityRisk.High,
            title = "Edit project files",
            description = "Create, modify, rename, or delete files inside your project folders.",
        ),
        LinkoraModuleCapabilities.RUNTIME_STATUS to CapabilityMetadata(
            id = LinkoraModuleCapabilities.RUNTIME_STATUS,
            risk = LinkoraCapabilityRisk.Low,
            title = "Inspect runtimes",
            description = "List runtimes, read status and logs, and subscribe to runtime state events.",
        ),
        LinkoraModuleCapabilities.RUNTIME_CONTROL to CapabilityMetadata(
            id = LinkoraModuleCapabilities.RUNTIME_CONTROL,
            risk = LinkoraCapabilityRisk.Medium,
            title = "Control runtimes",
            description = "Start, stop, restart, and invoke runtime actions.",
        ),
        LinkoraModuleCapabilities.DATABASE_CONTROL to CapabilityMetadata(
            id = LinkoraModuleCapabilities.DATABASE_CONTROL,
            risk = LinkoraCapabilityRisk.High,
            title = "Control databases",
            description = "List databases, run queries, and import or export database dumps.",
        ),
        LinkoraModuleCapabilities.NETWORK_PUBLISH to CapabilityMetadata(
            id = LinkoraModuleCapabilities.NETWORK_PUBLISH,
            risk = LinkoraCapabilityRisk.Medium,
            title = "Publish projects",
            description = "Check publishing status and start or stop local/public publishing.",
        ),
        LinkoraModuleCapabilities.NETWORK_TUNNEL_CONTROL to CapabilityMetadata(
            id = LinkoraModuleCapabilities.NETWORK_TUNNEL_CONTROL,
            risk = LinkoraCapabilityRisk.Medium,
            title = "Control tunnels",
            description = "Start, stop, and monitor Cloudflare or public tunnel state.",
        ),
        LinkoraModuleCapabilities.NETWORK_HOSTNAME_PROVISION to CapabilityMetadata(
            id = LinkoraModuleCapabilities.NETWORK_HOSTNAME_PROVISION,
            risk = LinkoraCapabilityRisk.High,
            title = "Provision hostnames",
            description = "Request or release public hostnames on your behalf.",
        ),
        LinkoraModuleCapabilities.PANEL_SERVE to CapabilityMetadata(
            id = LinkoraModuleCapabilities.PANEL_SERVE,
            risk = LinkoraCapabilityRisk.Medium,
            title = "Serve web panel",
            description = "Register a local web dashboard routed through Linkora's proxy.",
        ),
        LinkoraModuleCapabilities.AGENT_CONTROL to CapabilityMetadata(
            id = LinkoraModuleCapabilities.AGENT_CONTROL,
            risk = LinkoraCapabilityRisk.High,
            title = "Automation control",
            description = "Reserved for automated agent operations.",
        ),
    )

    val methodToCapability: Map<String, String> = mapOf(
        // projects.read
        "projects.list" to LinkoraModuleCapabilities.PROJECTS_READ,
        "projects.get" to LinkoraModuleCapabilities.PROJECTS_READ,
        // projects.write
        "projects.import" to LinkoraModuleCapabilities.PROJECTS_WRITE,
        "projects.delete" to LinkoraModuleCapabilities.PROJECTS_WRITE,
        "projects.setSettings" to LinkoraModuleCapabilities.PROJECTS_WRITE,
        // files.edit
        "files.write" to LinkoraModuleCapabilities.FILES_EDIT,
        "files.delete" to LinkoraModuleCapabilities.FILES_EDIT,
        "files.rename" to LinkoraModuleCapabilities.FILES_EDIT,
        // runtime.status
        "runtimes.list" to LinkoraModuleCapabilities.RUNTIME_STATUS,
        "runtime.status" to LinkoraModuleCapabilities.RUNTIME_STATUS,
        // runtime.control
        "runtime.start" to LinkoraModuleCapabilities.RUNTIME_CONTROL,
        "runtime.stop" to LinkoraModuleCapabilities.RUNTIME_CONTROL,
        "runtime.restart" to LinkoraModuleCapabilities.RUNTIME_CONTROL,
        "runtime.invoke" to LinkoraModuleCapabilities.RUNTIME_CONTROL,
        // database.control
        "db.list" to LinkoraModuleCapabilities.DATABASE_CONTROL,
        "db.query" to LinkoraModuleCapabilities.DATABASE_CONTROL,
        "db.import" to LinkoraModuleCapabilities.DATABASE_CONTROL,
        // network.publish
        "publish.status" to LinkoraModuleCapabilities.NETWORK_PUBLISH,
        "publish.start" to LinkoraModuleCapabilities.NETWORK_PUBLISH,
        "publish.stop" to LinkoraModuleCapabilities.NETWORK_PUBLISH,
        // network.tunnel.control
        "tunnel.start" to LinkoraModuleCapabilities.NETWORK_TUNNEL_CONTROL,
        "tunnel.stop" to LinkoraModuleCapabilities.NETWORK_TUNNEL_CONTROL,
        "tunnel.status" to LinkoraModuleCapabilities.NETWORK_TUNNEL_CONTROL,
        // network.hostname.provision
        "hostname.request" to LinkoraModuleCapabilities.NETWORK_HOSTNAME_PROVISION,
        "hostname.release" to LinkoraModuleCapabilities.NETWORK_HOSTNAME_PROVISION,
        // panel.serve
        "panel.register" to LinkoraModuleCapabilities.PANEL_SERVE,
    )

    val streamToCapability: Map<String, String> = mapOf(
        "files.read" to LinkoraModuleCapabilities.PROJECTS_READ,
        "runtime.logs" to LinkoraModuleCapabilities.RUNTIME_STATUS,
        "db.export" to LinkoraModuleCapabilities.DATABASE_CONTROL,
    )

    val eventToCapability: Map<String, String> = mapOf(
        LinkoraModularContract.HostEvents.PROJECT_CHANGED to LinkoraModuleCapabilities.PROJECTS_READ,
        LinkoraModularContract.HostEvents.RUNTIME_STATE to LinkoraModuleCapabilities.RUNTIME_STATUS,
        LinkoraModularContract.HostEvents.RUNTIME_CRASHED to LinkoraModuleCapabilities.RUNTIME_STATUS,
        LinkoraModularContract.HostEvents.TUNNEL_STATE to LinkoraModuleCapabilities.NETWORK_TUNNEL_CONTROL,
    )

    fun requiredForMethod(method: String): String? = methodToCapability[method]
    fun requiredForStream(stream: String): String? = streamToCapability[stream]
    fun requiredForEvent(event: String): String? = eventToCapability[event]
    fun metadata(capability: String): CapabilityMetadata? = definitions[capability]
}
