package top.linkora.mobile.pccontrol

import android.content.Context
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import top.linkora.mobile.nginx.NginxBinary
import top.linkora.mobile.nginx.NginxConfigStore
import top.linkora.mobile.nginx.NginxMode
import top.linkora.mobile.nginx.NginxRuntimeService
import top.linkora.mobile.nginx.NginxRuntimeStatus
import top.linkora.mobile.runtime.RuntimePackState
import top.linkora.mobile.runtime.RuntimePacks

data class PcControlNginxResponse(
    val statusCode: Int,
    val jsonBody: String,
    val ok: Boolean,
    val auditSubject: String,
)

class PcControlNginxHandler(context: Context) {
    private val appContext = context.applicationContext

    fun handleAction(rawBody: String): PcControlNginxResponse {
        val request = runCatching {
            if (rawBody.isBlank()) JSONObject() else JSONObject(rawBody)
        }.getOrElse {
            return error(400, "nginx_malformed", "Request body must be valid JSON.", "nginx:malformed")
        }

        val action = request.optString("action").trim().lowercase()
        if (action.isEmpty()) {
            return error(400, "nginx_action_required", "Provide an Nginx action.", "nginx:missing_action")
        }

        val inspection = RuntimePacks.inspectNginx(appContext)
        if (inspection.state != RuntimePackState.Ready && action != "status") {
            return error(409, "nginx_unavailable", inspection.message, "nginx:$action:unavailable")
        }

        return try {
            when (action) {
                "status" -> ok(statusJson(inspection.state == RuntimePackState.Ready, inspection.message), "nginx:status")
                "start" -> {
                    NginxRuntimeService.start(appContext)
                    ok(statusJson(true, "Starting Nginx...").put("accepted", true), "nginx:start")
                }
                "stop" -> {
                    NginxRuntimeService.stop(appContext)
                    ok(statusJson(true, "Stopping Nginx...").put("accepted", true), "nginx:stop")
                }
                "restart" -> {
                    NginxRuntimeService.restart(appContext)
                    ok(statusJson(true, "Restarting Nginx...").put("accepted", true), "nginx:restart")
                }
                "logs" -> {
                    val lines = NginxRuntimeService.readRecentLogs(appContext)
                    val arr = JSONArray()
                    lines.forEach(arr::put)
                    ok(
                        JSONObject()
                            .put("ok", true)
                            .put("lines", arr)
                            .put("count", lines.size),
                        "nginx:logs",
                    )
                }
                "config" -> {
                    val settings = NginxConfigStore.loadSettings(appContext)
                    val configText = NginxConfigStore.readConfigText(appContext)
                    ok(
                        statusJson(true, NginxRuntimeStatus.state.value.message)
                            .put("config", configText)
                            .put("useCustomConfig", settings.useCustomConfig),
                        "nginx:config",
                    )
                }
                "test" -> {
                    NginxConfigStore.ensureLayout(appContext)
                    val draft = request.optString("config", "")
                    val testResult = if (draft.isNotBlank()) {
                        val temp = File(NginxConfigStore.tempDir(appContext), "panel-test-nginx.conf")
                        temp.writeText(draft)
                        try {
                            NginxRuntimeService.runConfigTest(appContext, temp)
                        } finally {
                            temp.delete()
                        }
                    } else {
                        NginxRuntimeService.runConfigTest(appContext)
                    }
                    ok(
                        JSONObject()
                            .put("ok", testResult.ok)
                            .put("valid", testResult.ok)
                            .put("exitCode", testResult.exitCode)
                            .put("output", testResult.output),
                        if (testResult.ok) "nginx:test:ok" else "nginx:test:invalid",
                    )
                }
                "savesettings" -> {
                    val current = NginxConfigStore.loadSettings(appContext)
                    val next = current.copy(
                        mode = if (request.has("mode")) NginxMode.fromWire(request.optString("mode")) else current.mode,
                        listenPort = if (request.has("listenPort")) request.optInt("listenPort", current.listenPort) else current.listenPort,
                        lanAccess = if (request.has("lanAccess")) request.optBoolean("lanAccess", current.lanAccess) else current.lanAccess,
                        upstreamHost = if (request.has("upstreamHost")) request.optString("upstreamHost", current.upstreamHost) else current.upstreamHost,
                        upstreamPort = if (request.has("upstreamPort")) request.optInt("upstreamPort", current.upstreamPort) else current.upstreamPort,
                        useCustomConfig = false,
                    )
                    val saved = NginxConfigStore.saveSettings(appContext, next)
                    val generated = NginxConfigStore.resetToGeneratedConfig(appContext)
                    NginxRuntimeStatus.setSettings(saved)
                    val test = NginxRuntimeService.runConfigTest(appContext)
                    if (!test.ok) {
                        return error(400, "nginx_config_invalid", test.output, "nginx:savesettings:invalid")
                    }
                    if (NginxRuntimeStatus.state.value.isRunning) {
                        NginxRuntimeService.restart(appContext)
                    }
                    ok(
                        statusJson(true, "Saved Nginx settings (${saved.mode.label}).")
                            .put("config", generated)
                            .put("testOutput", test.output),
                        "nginx:savesettings",
                    )
                }
                "saveconfig" -> {
                    val draft = request.optString("config")
                    require(draft.isNotBlank()) { "Provide nginx.conf content." }
                    NginxConfigStore.ensureLayout(appContext)
                    val temp = File(NginxConfigStore.tempDir(appContext), "panel-candidate-nginx.conf")
                    temp.writeText(draft)
                    val test = try {
                        NginxRuntimeService.runConfigTest(appContext, temp)
                    } finally {
                        temp.delete()
                    }
                    if (!test.ok) {
                        return error(400, "nginx_config_invalid", test.output, "nginx:saveconfig:invalid")
                    }
                    NginxConfigStore.writeCustomConfig(appContext, draft)
                    NginxRuntimeStatus.setSettings(NginxConfigStore.loadSettings(appContext))
                    if (NginxRuntimeStatus.state.value.isRunning) {
                        NginxRuntimeService.restart(appContext)
                    }
                    ok(
                        statusJson(true, "Validated and saved custom nginx.conf.")
                            .put("config", draft)
                            .put("testOutput", test.output),
                        "nginx:saveconfig",
                    )
                }
                "resetconfig" -> {
                    val generated = NginxConfigStore.resetToGeneratedConfig(appContext)
                    NginxRuntimeStatus.setSettings(NginxConfigStore.loadSettings(appContext))
                    if (NginxRuntimeStatus.state.value.isRunning) {
                        NginxRuntimeService.restart(appContext)
                    }
                    ok(
                        statusJson(true, "Reset nginx.conf to Linkora default.")
                            .put("config", generated),
                        "nginx:resetconfig",
                    )
                }
                else -> error(400, "nginx_unknown_action", "Unsupported Nginx action: $action", "nginx:unknown:$action")
            }
        } catch (err: IllegalArgumentException) {
            error(400, "nginx_invalid_request", err.message ?: "Invalid Nginx request.", "nginx:$action:invalid")
        } catch (err: Exception) {
            error(500, "nginx_error", err.message ?: "Nginx request failed.", "nginx:$action:error")
        }
    }

    private fun statusJson(ready: Boolean, fallbackMessage: String): JSONObject {
        val state = NginxRuntimeStatus.state.value
        val settings = NginxConfigStore.loadSettings(appContext)
        return JSONObject()
            .put("ok", true)
            .put("installed", ready)
            .put("version", NginxBinary.VERSION)
            .put("phase", state.phase.name)
            .put("running", state.isRunning)
            .put("busy", state.isBusy)
            .put("mode", settings.mode.wireValue)
            .put("modeLabel", settings.mode.label)
            .put("listenPort", settings.listenPort)
            .put("lanAccess", settings.lanAccess)
            .put("upstreamHost", settings.upstreamHost)
            .put("upstreamPort", settings.upstreamPort)
            .put("upstreamUrl", settings.upstreamUrl)
            .put("endpoint", settings.endpoint)
            .put("useCustomConfig", settings.useCustomConfig)
            .put("uptimeSeconds", state.uptimeSeconds)
            .put("memoryMb", state.memoryMb)
            .put("message", if (ready) state.message else fallbackMessage)
    }

    private fun ok(body: JSONObject, subject: String) = PcControlNginxResponse(
        statusCode = 200,
        jsonBody = body.toString(),
        ok = true,
        auditSubject = subject,
    )

    private fun error(status: Int, code: String, message: String, subject: String) = PcControlNginxResponse(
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
