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
                    require(key.isNotEmpty()) { "Key name is required." }
                    ValkeyClient.setString(creds, key, value, ttl)
                    ok(
                        JSONObject()
                            .put("ok", true)
                            .put("key", key)
                            .put("message", "Saved key \"$key\"."),
                        "valkey:set",
                    )
                }
                "delete" -> {
                    val creds = requireRunningCredentials()
                    val key = request.optString("key").trim()
                    require(key.isNotEmpty()) { "Key name is required." }
                    val removed = ValkeyClient.deleteKey(creds, key)
                    ok(
                        JSONObject()
                            .put("ok", true)
                            .put("key", key)
                            .put("deleted", removed)
                            .put("message", if (removed > 0L) "Deleted key \"$key\"." else "Key \"$key\" did not exist."),
                        "valkey:delete",
                    )
                }
                "command" -> {
                    val creds = requireRunningCredentials()
                    val command = request.optString("command").trim()
                    require(command.isNotEmpty()) { "Enter a Valkey command." }
                    val started = System.currentTimeMillis()
                    val output = ValkeyClient.executeCommand(creds, command)
                    val elapsedMs = (System.currentTimeMillis() - started).coerceAtLeast(0L)
                    ok(
                        JSONObject()
                            .put("ok", true)
                            .put("command", command)
                            .put("output", output)
                            .put("elapsedMs", elapsedMs),
                        "valkey:command",
                    )
                }
                else -> error(400, "valkey_unknown_action", "Unsupported Valkey action: $action", "valkey:unknown:$action")
            }
        } catch (err: IllegalArgumentException) {
            error(400, "valkey_invalid_request", err.message ?: "Invalid Valkey request.", "valkey:$action:invalid")
        } catch (err: IllegalStateException) {
            error(409, "valkey_not_running", err.message ?: "Valkey server is not running.", "valkey:$action:state")
        } catch (err: Exception) {
            error(500, "valkey_error", err.message ?: "Valkey request failed.", "valkey:$action:error")
        }
    }

    private fun requireRunningCredentials() = ValkeyCredentialStore.load(appContext).also {
        check(ValkeyRuntimeStatus.state.value.isRunning) {
            "Valkey server is stopped. Start Valkey first."
        }
    }

    private fun handleStatus(ready: Boolean, inspectionMessage: String): PcControlValkeyResponse {
        val state = ValkeyRuntimeStatus.state.value
        val json = statusJson(ready, if (ready) state.message else inspectionMessage)
        if (ready && state.isRunning) {
            runCatching { ValkeyClient.stats(ValkeyCredentialStore.load(appContext)) }.onSuccess { stats ->
                json.put("keyCount", stats.keyCount)
                json.put("usedMemoryHuman", stats.usedMemoryHuman)
                json.put("connectedClients", stats.connectedClients)
            }
        }
        return ok(json, "valkey:status")
    }

    private fun statusJson(ready: Boolean, message: String): JSONObject {
        val state = ValkeyRuntimeStatus.state.value
        val creds = ValkeyCredentialStore.load(appContext)
        return JSONObject()
            .put("ok", true)
            .put("installed", ready)
            .put("version", ValkeyBinary.VERSION)
            .put("phase", state.phase.name)
            .put("running", state.isRunning)
            .put("busy", state.isBusy)
            .put("host", creds.host)
            .put("port", creds.port)
            .put("endpoint", creds.endpoint)
            .put("redactedUri", creds.redactedUri)
            .put("uptimeSeconds", state.uptimeSeconds)
            .put("memoryMb", state.memoryMb)
            .put("message", message)
    }

    private fun ok(body: JSONObject, subject: String) = PcControlValkeyResponse(
        statusCode = 200,
        jsonBody = body.toString(),
        ok = true,
        auditSubject = subject,
    )

    private fun error(status: Int, code: String, message: String, subject: String) = PcControlValkeyResponse(
        statusCode = status,
        jsonBody = JSONObject()
            .put("ok", false)
            .put("error", code)
            .put("message", message)
            .toString(),
        ok = false,
        auditSubject = subject,
    )
}
