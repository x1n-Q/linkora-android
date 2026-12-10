package top.linkora.extension.sample.monitor

import top.linkora.extension.sdk.ActionContext
import top.linkora.extension.sdk.ActionResult
import top.linkora.extension.sdk.LinkoraExtensionService
import top.linkora.extension.sdk.LinkoraHostClient

class SampleExtensionService : LinkoraExtensionService() {

    override fun onAction(actionId: String, context: ActionContext): ActionResult {
        return when (actionId) {
            "openMain" -> ActionResult.launchAction("top.linkora.extension.sample.monitor.OPEN")
            "statusCard" -> {
                runCatching {
                    LinkoraHostClient(applicationContext).use { client ->
                        val hello = client.connect()
                        if (!hello.grantedCapabilities.contains("runtime.status")) {
                            return ActionResult.card(
                                mapOf(
                                    "Status" to "Awaiting approval (runtime.status)",
                                    "Trust" to hello.trustTier,
                                ),
                            )
                        }
                        val resp = client.call("runtimes.list")
                        @Suppress("UNCHECKED_CAST")
                        val runtimes = (resp["runtimes"] as? List<Map<String, Any?>>).orEmpty()
                        val running = runtimes.count { it["state"] == "running" }
                        ActionResult.card(
                            mapOf(
                                "Modular Runtimes" to "${runtimes.size} installed ($running running)",
                                "Host" to "v${hello.hostVersion}",
                            ),
                        )
                    }
                }.getOrElse { err ->
                    ActionResult.failure(err.message ?: "Could not query Linkora Host API.")
                }
            }
            else -> ActionResult.unsupported(actionId)
        }
    }
}
