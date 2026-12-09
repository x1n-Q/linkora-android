package top.linkora.mobile.pccontrol

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import top.linkora.mobile.runtime.RuntimePackState
import top.linkora.mobile.runtime.RuntimePacks
import top.linkora.mobile.valkey.ValkeyBinary
import top.linkora.mobile.valkey.ValkeyClient
import top.linkora.mobile.valkey.ValkeyCredentialStore
import top.linkora.mobile.valkey.ValkeyRuntimeService
import top.linkora.mobile.valkey.ValkeyRuntimeStatus

data class PcControlValkeyResponse(
    val statusCode: Int,
    val jsonBody: String,
    val ok: Boolean,
    val auditSubject: String,
)

class PcControlValkeyHandler(context: Context) {
    private val appContext = context.applicationContext

    fun handleAction(rawBody: String): PcControlValkeyResponse {
        val request = runCatching {
            if (rawBody.isBlank()) JSONObject() else JSONObject(rawBody)
        }.getOrElse {
            return error(400, "valkey_malformed", "Request body must be valid JSON.", "valkey:malformed")
        }

        val action = request.optString("action").trim().lowercase()
        if (action.isEmpty()) {
            return error(400, "valkey_action_required", "Provide a Valkey action.", "valkey:missing_action")
        }

        val inspection = RuntimePacks.inspectValkey(appContext)
        if (inspection.state != RuntimePackState.Ready && action != "status") {
            return error(
                409,
                "valkey_unavailable",
                inspection.message,
                "valkey:$action:unavailable",
            )
        }

        return try {
            when (action) {
                "status" -> handleStatus(inspection.state == RuntimePackState.Ready, inspection.message)
                "start" -> {
                    ValkeyRuntimeService.start(appContext)
                    ok(statusJson(true, "Starting Valkey server...").put("accepted", true), "valkey:start")
                }
                "stop" -> {
                    ValkeyRuntimeService.stop(appContext)
                    ok(statusJson(true, "Stopping Valkey server...").put("accepted", true), "valkey:stop")
                }
                "restart" -> {
                    ValkeyRuntimeService.restart(appContext)
                    ok(statusJson(true, "Restarting Valkey server...").put("accepted", true), "valkey:restart")
                }
                "logs" -> {
                    val state = ValkeyRuntimeStatus.state.value
                    val lines = JSONArray()
                    state.logs.forEach(lines::put)
                    ok(
                        JSONObject()
                            .put("ok", true)
                            .put("lines", lines)
                            .put("count", state.logs.size),
                        "valkey:logs",
                    )
                }
                "keys" -> {
                    val creds = requireRunningCredentials()
                    val pattern = request.optString("pattern", "*").trim().ifEmpty { "*" }
                    val limit = request.optInt("limit", 100).coerceIn(1, 200)
                    val stats = ValkeyClient.stats(creds)
                    val keys = ValkeyClient.scanKeys(creds, pattern, limit)
                    val keysJson = JSONArray()
                    keys.forEach { entry ->
                        keysJson.put(
                            JSONObject()
                                .put("key", entry.key)
                                .put("type", entry.type)
                                .put("ttlSeconds", entry.ttlSeconds),
                        )
                    }
                    ok(
                        JSONObject()
                            .put("ok", true)
                            .put("endpoint", creds.endpoint)
                            .put("keyCount", stats.keyCount)
                            .put("usedMemoryHuman", stats.usedMemoryHuman)
                            .put("uptimeSeconds", stats.uptimeSeconds)
                            .put("connectedClients", stats.connectedClients)
                            .put("keys", keysJson),
                        "valkey:keys",
                    )
                }
                "get" -> {
                    val creds = requireRunningCredentials()
                    val key = request.optString("key").trim()
                    require(key.isNotEmpty()) { "Key name is required." }
                    val detail = ValkeyClient.inspectKey(creds, key)
                    ok(
                        JSONObject()
                            .put("ok", true)
                            .put("key", detail.key)
                            .put("type", detail.type)
                            .put("ttlSeconds", detail.ttlSeconds)
                            .put("value", detail.value),
                        "valkey:get",
                    )
                }
                "set" -> {
                    val creds = requireRunningCredentials()
                    val key = request.optString("key").trim()
                    val value = request.optString("value")
                    val ttlRaw = request.optLong("ttlSeconds", -1L)
                    val ttl = ttlRaw.takeIf { it > 0L }
