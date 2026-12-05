package top.linkora.extension.pccontrol

import android.app.Service
import android.content.Intent
import android.os.IBinder
import top.linkora.module.contract.ILinkoraModule
import top.linkora.module.contract.LinkoraModuleCapabilities
import top.linkora.module.contract.LinkoraModuleContract
import top.linkora.module.contract.LinkoraModuleDescriptor
import top.linkora.module.contract.LinkoraModuleKind
import top.linkora.module.contract.LinkoraModuleWire

class LinkoraModuleService : Service() {
    private val descriptor = LinkoraModuleDescriptor(
        id = "top.linkora.extension.pc-control",
        name = "Linkora Server Management",
        kind = LinkoraModuleKind.Extension,
        version = "0.1.0",
        minimumHostApi = 1,
        maximumHostApi = 1,
        capabilities = setOf(
            LinkoraModuleCapabilities.PANEL_SERVE,
            LinkoraModuleCapabilities.PROJECTS_READ,
            LinkoraModuleCapabilities.PROJECTS_WRITE,
            LinkoraModuleCapabilities.RUNTIME_STATUS,
            LinkoraModuleCapabilities.RUNTIME_CONTROL,
            LinkoraModuleCapabilities.DATABASE_CONTROL,
            LinkoraModuleCapabilities.NETWORK_PUBLISH,
        ),
    )

    private val binder = object : ILinkoraModule.Stub() {
        override fun protocolVersion(): Int = LinkoraModuleContract.PROTOCOL_VERSION

        override fun descriptor(): String = LinkoraModuleWire.encodeDescriptor(descriptor)

        override fun call(request: String?): String {
            val fields = runCatching { LinkoraModuleWire.decode(request.orEmpty()) }
                .getOrElse { return response("invalid_request", it.message ?: "Invalid request.") }
            return when (fields["action"]) {
                "status" -> LinkoraModuleWire.encode(
                    linkedMapOf(
                        "status" to "ok",
                        "activated" to PcControlSessionStore(this@LinkoraModuleService).isActivated().toString(),
                        "listener" to PcControlLanStateHolder.state,
                    ),
                )
                else -> response("unsupported_action", "This module action is not supported.")
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? =
        binder.takeIf { intent?.action == LinkoraModuleContract.DISCOVERY_ACTION }

    private fun response(code: String, message: String): String = LinkoraModuleWire.encode(
        linkedMapOf(
            "status" to "error",
            "code" to code,
            "message" to message.take(160),
        ),
    )
}
