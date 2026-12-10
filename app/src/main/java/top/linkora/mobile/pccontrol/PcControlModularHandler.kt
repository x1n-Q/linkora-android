package top.linkora.mobile.pccontrol

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import top.linkora.mobile.platform.GenericRuntimeHolder
import top.linkora.mobile.platform.GenericRuntimeInstanceState
import top.linkora.module.contract.GenericRuntimeState

data class PcControlModularResponse(
    val statusCode: Int,
    val jsonBody: String,
    val ok: Boolean,
    val auditSubject: String,
)

/**
 * Generic PC Server Management handler for ALL v3 Modular Runtimes
 * (`top.linkora.runtime.v3.BIND`). Works with any official or community runtime
 * without per-language code in Linkora Core.
 */
class PcControlModularHandler(context: Context) {
    private val appContext = context.applicationContext
    private val manager = GenericRuntimeHolder.get(appContext)

    fun handleAction(rawBody: String): PcControlModularResponse {
        val req = runCatching {
            if (rawBody.isBlank()) JSONObject() else JSONObject(rawBody)
        }.getOrElse {
            return error(400, "modular_malformed", "Request body must be valid JSON.", "modular:malformed")
        }

        val action = req.optString("action").trim().lowercase()
        if (action.isEmpty()) {
            return error(400, "modular_action_required", "Provide a modular runtime action.", "modular:missing_action")
        }

        manager.refreshDiscovery()

        if (action == "list") {
            val arr = JSONArray()
            manager.runtimes.value.values.forEach { arr.put(instanceToJson(it)) }
            return ok(JSONObject().put("ok", true).put("runtimes", arr), "modular:list")
        }

        val runtimeId = req.optString("runtimeId").trim()
        if (runtimeId.isEmpty()) {
            return error(400, "modular_runtime_required", "Provide runtimeId.", "modular:$action:missing_id")
        }
        val instance = manager.runtimes.value[runtimeId]
            ?: return error(404, "modular_not_found", "Modular runtime '$runtimeId' is not installed.", "modular:$action:not_found")

        return try {
            when (action) {
                "status" -> {
                    manager.refreshStatusAndLogs(runtimeId)
                    ok(instanceToJson(manager.runtimes.value[runtimeId] ?: instance).put("ok", true), "modular:status:$runtimeId")
                }
                "start" -> {
                    val entry = req.optString("entry").takeIf(String::isNotBlank)
                    val bindHost = req.optString("bindHost").takeIf(String::isNotBlank) ?: "127.0.0.1"
                    manager.startRuntime(runtimeId = runtimeId, entry = entry, bindHost = bindHost)
                    ok(
                        instanceToJson(manager.runtimes.value[runtimeId] ?: instance)
                            .put("ok", true)
                            .put("accepted", true),
                        "modular:start:$runtimeId",
                    )
                }
                "stop" -> {
                    manager.stopRuntime(runtimeId)
                    ok(
                        instanceToJson(manager.runtimes.value[runtimeId] ?: instance)
                            .put("ok", true)
                            .put("accepted", true),
                        "modular:stop:$runtimeId",
                    )
                }
                "restart" -> {
                    manager.stopRuntime(runtimeId)
                    manager.startRuntime(runtimeId)
                    ok(
                        instanceToJson(manager.runtimes.value[runtimeId] ?: instance)
                            .put("ok", true)
                            .put("accepted", true),
                        "modular:restart:$runtimeId",
                    )
                }
                "logs" -> {
                    manager.refreshStatusAndLogs(runtimeId)
                    val latest = manager.runtimes.value[runtimeId] ?: instance
                    val lines = JSONArray()
                    latest.logs.takeLast(200).forEach(lines::put)
                    ok(
                        JSONObject()
                            .put("ok", true)
                            .put("runtimeId", runtimeId)
                            .put("lines", lines)
                            .put("count", lines.length()),
                        "modular:logs:$runtimeId",
                    )
                }
                "savesettings" -> {
                    val settingsObj = req.optJSONObject("settings")
                        ?: return error(400, "modular_settings_required", "Provide a settings JSON object.", "modular:savesettings:invalid")
                    val next = linkedMapOf<String, String>()
                    settingsObj.keys().forEach { key ->
                        next[key] = settingsObj.optString(key, "")
                    }
                    manager.saveSettings(runtimeId, next)
                    ok(
                        instanceToJson(manager.runtimes.value[runtimeId] ?: instance)
                            .put("ok", true)
                            .put("message", "Saved settings for ${instance.runtime.descriptor.name}."),
                        "modular:savesettings:$runtimeId",
                    )
                }
                "invoke" -> {
                    val invokeAction = req.optString("invokeAction").trim()
                    if (invokeAction.isEmpty()) {
                        return error(400, "modular_invoke_required", "Provide invokeAction.", "modular:invoke:missing")
                    }
                    val argsObj = req.optJSONObject("args")
                    val argsMap = linkedMapOf<String, String>()
                    argsObj?.keys()?.forEach { key ->
                        argsMap[key] = argsObj.optString(key, "")
                    }
                    manager.invokeAction(runtimeId, invokeAction, argsMap)
                    ok(
                        JSONObject()
                            .put("ok", true)
                            .put("accepted", true)
                            .put("runtimeId", runtimeId)
                            .put("invokeAction", invokeAction),
                        "modular:invoke:$runtimeId:$invokeAction",
                    )
                }
                else -> error(400, "modular_unknown_action", "Unsupported modular runtime action: $action", "modular:unknown:$action")
            }
        } catch (err: Exception) {
            error(500, "modular_error", err.message ?: "Modular runtime request failed.", "modular:$action:error")
        }
    }

    private fun instanceToJson(inst: GenericRuntimeInstanceState): JSONObject {
        val desc = inst.runtime.descriptor
        val st = inst.status
        val running = st.state == GenericRuntimeState.Running || st.state == GenericRuntimeState.Starting
        val settingsArr = JSONArray()
        desc.settings.forEach { s ->
            val obj = JSONObject()
                .put("key", s.key)
                .put("type", s.type.wireValue)
                .put("label", s.label)
                .put("required", s.required)
            if (s.defaultValue != null) obj.put("default", s.defaultValue)
            if (s.min != null) obj.put("min", s.min)
            if (s.max != null) obj.put("max", s.max)
            if (s.options.isNotEmpty()) {
                val opts = JSONArray()
                s.options.forEach(opts::put)
                obj.put("options", opts)
            }
            settingsArr.put(obj)
        }
        val actionsArr = JSONArray()
        desc.actions.forEach { a ->
            actionsArr.put(
                JSONObject()
                    .put("id", a.id)
                    .put("label", a.label)
                    .put("longRunning", a.longRunning),
            )
        }
        val valuesObj = JSONObject()
        inst.settings.forEach { (k, v) -> valuesObj.put(k, v) }

        return JSONObject()
            .put("id", desc.id)
            .put("name", desc.name)
            .put("version", desc.version)
            .put("kind", desc.kind.wireValue)
            .put("kindLabel", desc.kind.label)
            .put("packageName", inst.runtime.packageName)
            .put("trustTier", inst.runtime.trustTier.wireValue)
            .put("trustLabel", inst.runtime.trustTier.label)
            .put("state", st.state.wireValue)
            .put("running", running)
            .put("busy", inst.busy)
            .put("pid", st.pid)
            .put("port", st.port)
            .put("bindHost", st.bindHost)
            .put("memoryMb", st.memoryMb)
            .put("message", st.message)
            .put("lastActionMessage", inst.lastActionMessage)
            .put("lastError", inst.lastError)
            .put("settingsSpec", settingsArr)
            .put("settingsValues", valuesObj)
            .put("actions", actionsArr)
    }

    private fun ok(body: JSONObject, subject: String) = PcControlModularResponse(
        statusCode = 200,
        jsonBody = body.toString(),
        ok = true,
        auditSubject = subject,
    )

    private fun error(status: Int, code: String, message: String, subject: String) = PcControlModularResponse(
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
