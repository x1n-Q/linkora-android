package top.linkora.extension.sdk

import android.app.Service
import android.content.Intent
import android.os.IBinder
import top.linkora.module.contract.ContractErrorEnvelope
import top.linkora.module.contract.ContractJson
import top.linkora.module.contract.ExtensionDescriptor
import top.linkora.module.contract.ILinkoraGenericExtension
import top.linkora.module.contract.LinkoraErrorCode
import top.linkora.module.contract.LinkoraModularContract

data class ActionContext(
    val projectId: String? = null,
    val runtimeId: String? = null,
    val extras: Map<String, Any?> = emptyMap(),
)

sealed class ActionResult {
    data class Toast(val message: String) : ActionResult()
    data class Card(val fields: Map<String, String>) : ActionResult()
    data class LaunchAction(val intentAction: String) : ActionResult()
    data class Unsupported(val actionId: String) : ActionResult()
    data class Failure(val message: String) : ActionResult()

    internal fun toJson(): String = when (this) {
        is Toast -> ContractJson.stringify(
            linkedMapOf("ok" to true, "kind" to "toast", "message" to message),
        )
        is Card -> ContractJson.stringify(
            linkedMapOf("ok" to true, "kind" to "card", "fields" to fields),
        )
        is LaunchAction -> ContractJson.stringify(
            linkedMapOf("ok" to true, "kind" to "launch", "intentAction" to intentAction),
        )
        is Unsupported -> ContractErrorEnvelope.encode(
            LinkoraErrorCode.UnsupportedVerb,
            "Unsupported extension action '$actionId'.",
        )
        is Failure -> ContractErrorEnvelope.encode(
            LinkoraErrorCode.RuntimeFailed,
            message,
        )
    }

    companion object {
        fun toast(message: String) = Toast(message)
        fun card(fields: Map<String, String>) = Card(fields)
        fun launchAction(intentAction: String) = LaunchAction(intentAction)
        fun unsupported(actionId: String = "") = Unsupported(actionId)
        fun failure(message: String) = Failure(message)
    }
}

/**
 * Base Android Service for any Linkora Generic Extension (official or community).
 *
 * Subclasses ship `assets/linkora-extension.json`, export intent action
 * `top.linkora.extension.v3.BIND`, and override [onAction] to power shelf tiles,
 * project actions, and dashboard status cards without Core hosting extension UI code.
 */
abstract class LinkoraExtensionService : Service() {

    private lateinit var extensionDescriptor: ExtensionDescriptor
    private var descriptorJsonCache: String = "{}"

    abstract fun onAction(actionId: String, context: ActionContext): ActionResult

    override fun onCreate() {
        super.onCreate()
        val raw = assets.open(LinkoraModularContract.ASSET_EXTENSION_DESCRIPTOR)
            .bufferedReader(Charsets.UTF_8)
            .use { it.readText() }
        extensionDescriptor = ExtensionDescriptor.fromJson(raw)
        descriptorJsonCache = extensionDescriptor.toJson()
    }

    override fun onBind(intent: Intent?): IBinder = binder

    private val binder = object : ILinkoraGenericExtension.Stub() {
        override fun protocolVersion(): Int = LinkoraModularContract.PROTOCOL_VERSION

        override fun descriptor(): String = descriptorJsonCache

        override fun onAction(actionId: String?, contextJson: String?): String {
            val safeId = actionId?.trim().orEmpty()
            val ctxObj = runCatching {
                if (contextJson.isNullOrBlank()) emptyMap() else ContractJson.parseObject(contextJson)
            }.getOrDefault(emptyMap())
            val ctx = ActionContext(
                projectId = ctxObj["projectId"] as? String,
                runtimeId = ctxObj["runtimeId"] as? String,
                extras = ctxObj,
            )
            return runCatching {
                this@LinkoraExtensionService.onAction(safeId, ctx).toJson()
            }.getOrElse { err ->
                ActionResult.failure(err.message ?: "Extension action '$safeId' failed.").toJson()
            }
        }
    }
}
