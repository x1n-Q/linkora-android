package top.linkora.module.contract

enum class GenericRuntimeState(val wireValue: String) {
    Idle("idle"),
    Preparing("preparing"),
    Starting("starting"),
    Running("running"),
    Stopping("stopping"),
    Failed("failed");

    companion object {
        fun fromWire(value: String): GenericRuntimeState =
            entries.firstOrNull { it.wireValue == value } ?: Idle
    }
}

data class RuntimePrepareRequest(
    val projectId: String,
    val projectUri: String,
    val revision: String = "",
) {
    fun toJson(): String = ContractJson.stringify(
        linkedMapOf(
            "projectId" to projectId,
            "projectUri" to projectUri,
            "revision" to revision,
        ),
    )

    companion object {
        fun fromJson(raw: String): RuntimePrepareRequest {
            val obj = ContractJson.parseObject(raw)
            return RuntimePrepareRequest(
                projectId = obj.reqString("projectId"),
                projectUri = obj.reqString("projectUri"),
                revision = obj.optString("revision").orEmpty(),
            )
        }
    }
}

data class RuntimeStartRequest(
    val projectId: String,
    val entry: String? = null,
    val port: Int? = null,
    val bindHost: String = "127.0.0.1",
    val env: Map<String, String> = emptyMap(),
    val settings: Map<String, String> = emptyMap(),
) {
    fun toJson(): String {
        val m = linkedMapOf<String, Any?>(
            "projectId" to projectId,
            "bindHost" to bindHost,
        )
        if (entry != null) m["entry"] = entry
        if (port != null) m["port"] = port
        if (env.isNotEmpty()) m["env"] = env
        if (settings.isNotEmpty()) m["settings"] = settings
        return ContractJson.stringify(m)
    }

    companion object {
        fun fromJson(raw: String): RuntimeStartRequest {
            val obj = ContractJson.parseObject(raw)
            return RuntimeStartRequest(
                projectId = obj.reqString("projectId"),
                entry = obj.optString("entry"),
                port = obj.optInt("port"),
                bindHost = obj.optString("bindHost")?.takeIf(String::isNotBlank) ?: "127.0.0.1",
                env = obj.optStringMap("env"),
                settings = obj.optStringMap("settings"),
            )
        }
    }
}

data class RuntimeStopRequest(
    val sessionId: String? = null,
    val graceMs: Long = 3_000L,
) {
    fun toJson(): String {
        val m = linkedMapOf<String, Any?>("graceMs" to graceMs)
        if (sessionId != null) m["sessionId"] = sessionId
        return ContractJson.stringify(m)
    }

    companion object {
        fun fromJson(raw: String): RuntimeStopRequest {
            if (raw.isBlank()) return RuntimeStopRequest()
            val obj = ContractJson.parseObject(raw)
            return RuntimeStopRequest(
                sessionId = obj.optString("sessionId"),
                graceMs = (obj.optLong("graceMs") ?: 3_000L).coerceIn(250L, 30_000L),
            )
        }
    }
}

data class RuntimeStatusResponse(
    val ok: Boolean = true,
    val sessionId: String? = null,
    val projectId: String? = null,
    val state: GenericRuntimeState = GenericRuntimeState.Idle,
    val pid: Int? = null,
    val port: Int? = null,
    val bindHost: String? = null,
    val uptimeMs: Long? = null,
    val rssKb: Long? = null,
    val exitCode: Int? = null,
    val message: String = "",
) {
    val memoryMb: Int? get() = rssKb?.let { ((it + 512L) / 1024L).toInt() }

    fun toJson(): String {
        val m = linkedMapOf<String, Any?>(
            "ok" to ok,
            "state" to state.wireValue,
            "message" to message,
        )
        if (sessionId != null) m["sessionId"] = sessionId
        if (projectId != null) m["projectId"] = projectId
        if (pid != null) m["pid"] = pid
        if (port != null) m["port"] = port
        if (bindHost != null) m["bindHost"] = bindHost
        if (uptimeMs != null) m["uptimeMs"] = uptimeMs
        if (rssKb != null) m["rssKb"] = rssKb
        if (exitCode != null) m["exitCode"] = exitCode
        return ContractJson.stringify(m)
    }

    companion object {
        fun fromJson(raw: String): RuntimeStatusResponse {
            val obj = ContractJson.parseObject(raw)
            return RuntimeStatusResponse(
                ok = obj.optBoolean("ok", true),
                sessionId = obj.optString("sessionId"),
                projectId = obj.optString("projectId"),
                state = GenericRuntimeState.fromWire(obj.optString("state") ?: "idle"),
                pid = obj.optInt("pid"),
                port = obj.optInt("port"),
                bindHost = obj.optString("bindHost"),
                uptimeMs = obj.optLong("uptimeMs"),
                rssKb = obj.optLong("rssKb"),
                exitCode = obj.optInt("exitCode"),
                message = obj.optString("message").orEmpty(),
            )
        }
    }
}

data class RuntimeLogsRequest(
    val sessionId: String? = null,
    val cursor: Long = 0L,
    val limit: Int = 200,
) {
    fun toJson(): String {
        val m = linkedMapOf<String, Any?>(
            "cursor" to cursor,
            "limit" to limit.coerceIn(1, 500),
        )
        if (sessionId != null) m["sessionId"] = sessionId
        return ContractJson.stringify(m)
    }

    companion object {
        fun fromJson(raw: String): RuntimeLogsRequest {
            if (raw.isBlank()) return RuntimeLogsRequest()
            val obj = ContractJson.parseObject(raw)
            return RuntimeLogsRequest(
                sessionId = obj.optString("sessionId"),
                cursor = (obj.optLong("cursor") ?: 0L).coerceAtLeast(0L),
                limit = (obj.optInt("limit") ?: 200).coerceIn(1, 500),
            )
        }
    }
}

data class RuntimeLogsResponse(
    val ok: Boolean = true,
    val lines: List<String> = emptyList(),
    val nextCursor: Long = 0L,
) {
    fun toJson(): String = ContractJson.stringify(
        linkedMapOf(
            "ok" to ok,
            "lines" to lines,
            "nextCursor" to nextCursor,
        ),
    )

    companion object {
        fun fromJson(raw: String): RuntimeLogsResponse {
            val obj = ContractJson.parseObject(raw)
            return RuntimeLogsResponse(
                ok = obj.optBoolean("ok", true),
                lines = obj.optStringList("lines"),
                nextCursor = obj.optLong("nextCursor") ?: 0L,
            )
        }
    }
}

data class RuntimeInvokeRequest(
    val action: String,
    val projectId: String? = null,
    val args: Map<String, String> = emptyMap(),
) {
    fun toJson(): String {
        val m = linkedMapOf<String, Any?>("action" to action)
        if (projectId != null) m["projectId"] = projectId
        if (args.isNotEmpty()) m["args"] = args
        return ContractJson.stringify(m)
    }

    companion object {
        fun fromJson(raw: String): RuntimeInvokeRequest {
            val obj = ContractJson.parseObject(raw)
            return RuntimeInvokeRequest(
                action = obj.reqString("action"),
                projectId = obj.optString("projectId"),
                args = obj.optStringMap("args"),
            )
        }
    }
}

data class RuntimeInvokeResponse(
    val ok: Boolean = true,
    val message: String = "",
    val output: String = "",
    val sessionId: String? = null,
    val error: String? = null,
) {
    fun toJson(): String {
        val m = linkedMapOf<String, Any?>(
            "ok" to ok,
            "message" to message,
        )
        if (output.isNotEmpty()) m["output"] = output
        if (sessionId != null) m["sessionId"] = sessionId
        if (error != null) m["error"] = error
        return ContractJson.stringify(m)
    }

    companion object {
        fun fromJson(raw: String): RuntimeInvokeResponse {
            val obj = ContractJson.parseObject(raw)
            return RuntimeInvokeResponse(
                ok = obj.optBoolean("ok", false),
                message = obj.optString("message").orEmpty(),
                output = obj.optString("output").orEmpty(),
                sessionId = obj.optString("sessionId"),
                error = obj.optString("error"),
            )
        }
    }
}

object ContractErrorEnvelope {
    fun encode(code: LinkoraErrorCode, message: String): String =
        ContractJson.stringify(
            linkedMapOf(
                "ok" to false,
                "error" to code.wireValue,
                "message" to message,
            ),
        )
}
