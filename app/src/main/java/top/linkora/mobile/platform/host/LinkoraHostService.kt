package top.linkora.mobile.platform.host

import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.ParcelFileDescriptor
import top.linkora.mobile.BuildConfig
import top.linkora.mobile.platform.GenericRuntimeHolder
import top.linkora.mobile.platform.GenericRuntimeManager
import top.linkora.mobile.platform.RuntimeRegistry
import top.linkora.module.contract.ContractErrorEnvelope
import top.linkora.module.contract.ContractJson
import top.linkora.module.contract.ILinkoraEventListener
import top.linkora.module.contract.ILinkoraHost
import top.linkora.module.contract.LinkoraErrorCode
import top.linkora.module.contract.LinkoraHostCapabilities
import top.linkora.module.contract.LinkoraModularContract
import top.linkora.module.contract.LinkoraTrustTier
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Public capability-gated Extension Host API exported by Linkora Core on
 * intent action `top.linkora.host.v2.BIND`.
 *
 * Authorization is enforced on every single Binder call via:
 * `Binder.getCallingUid() -> packageName -> signerSha256 -> GrantStore -> required capability`.
 * Official Linkora-signed extensions automatically receive full Official trust;
 * Community & Verified extensions receive only user-granted capabilities.
 */
class LinkoraHostService : Service() {

    private lateinit var grantStore: GrantStore
    private lateinit var runtimeManager: GenericRuntimeManager
    private val rateWindowByUid = ConcurrentHashMap<Int, ArrayDeque<Long>>()

    override fun onCreate() {
        super.onCreate()
        grantStore = GrantStore(applicationContext)
        runtimeManager = GenericRuntimeHolder.get(applicationContext)
    }

    override fun onBind(intent: Intent?): IBinder = binder

    private data class CallerIdentity(
        val uid: Int,
        val packageName: String,
        val signerSha256: String,
        val trustTier: LinkoraTrustTier,
    )

    private val binder = object : ILinkoraHost.Stub() {
        override fun protocolVersion(): Int = LinkoraModularContract.HOST_API_PROTOCOL_VERSION

        override fun hello(extensionInfoJson: String?): String {
            val caller = resolveCaller() ?: return ContractErrorEnvelope.encode(
                LinkoraErrorCode.UnauthorizedCaller,
                "Could not resolve calling extension package.",
            )
            val granted = effectiveCapabilities(caller)
            return ContractJson.stringify(
                linkedMapOf(
                    "ok" to true,
                    "hostVersion" to BuildConfig.VERSION_NAME,
                    "protocolVersion" to LinkoraModularContract.HOST_API_PROTOCOL_VERSION,
                    "packageName" to caller.packageName,
                    "trustTier" to caller.trustTier.wireValue,
                    "grantedCapabilities" to granted.sorted(),
                    "supportedMethods" to SUPPORTED_METHODS.sorted(),
                    "supportedEvents" to LinkoraModularContract.HostEvents.ALL.sorted(),
                ),
            )
        }

        override fun call(method: String?, argsJson: String?): String {
            val caller = resolveCaller() ?: return ContractErrorEnvelope.encode(
                LinkoraErrorCode.UnauthorizedCaller,
                "Could not resolve calling extension package.",
            )
            if (!checkRateLimit(caller.uid)) {
                return ContractErrorEnvelope.encode(
                    LinkoraErrorCode.RateLimited,
                    "Too many Host API calls. Retry with backoff.",
                )
            }
            val safeMethod = method?.trim().orEmpty()
            val requiredCap = LinkoraHostCapabilities.requiredForMethod(safeMethod)
                ?: return ContractErrorEnvelope.encode(
                    LinkoraErrorCode.UnsupportedMethod,
                    "Unsupported Host API method '$safeMethod'.",
                )
            if (requiredCap !in effectiveCapabilities(caller)) {
                return ContractJson.stringify(
                    linkedMapOf(
                        "ok" to false,
                        "error" to LinkoraErrorCode.CapabilityDenied.wireValue,
                        "capability" to requiredCap,
                        "message" to "Missing capability '$requiredCap' for method '$safeMethod'.",
                    ),
                )
            }
            val args = runCatching {
                if (argsJson.isNullOrBlank()) emptyMap() else ContractJson.parseObject(argsJson)
            }.getOrElse { err ->
                return ContractErrorEnvelope.encode(
                    LinkoraErrorCode.InvalidRequest,
                    err.message ?: "Malformed JSON arguments.",
                )
            }
            return dispatchMethod(safeMethod, args)
        }

        override fun openStream(method: String?, argsJson: String?): ParcelFileDescriptor? {
            val caller = resolveCaller() ?: return null
            val safeMethod = method?.trim().orEmpty()
            val requiredCap = LinkoraHostCapabilities.requiredForStream(safeMethod) ?: return null
            if (requiredCap !in effectiveCapabilities(caller)) return null
            // Phase 3 baseline: runtime.logs stream via GenericRuntimeManager
            if (safeMethod == "runtime.logs") {
                val args = runCatching { ContractJson.parseObject(argsJson.orEmpty()) }.getOrNull() ?: return null
                val runtimeId = args["runtimeId"] as? String ?: return null
                val snapshot = runtimeManager.runtimes.value[runtimeId]?.logs.orEmpty()
                val pipe = ParcelFileDescriptor.createPipe()
                Thread {
                    ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { out ->
                        snapshot.forEach { line -> out.write((line + "\n").toByteArray(Charsets.UTF_8)) }
                        out.flush()
                    }
                }.start()
                return pipe[0]
            }
            return null
        }

        override fun subscribe(eventsCsv: String?, listener: ILinkoraEventListener?) {
            if (listener == null) return
            val caller = resolveCaller() ?: return
            val requested = eventsCsv.orEmpty()
                .split(',')
                .map { it.trim() }
                .filter { it in LinkoraModularContract.HostEvents.ALL }
                .toSet()
            HostEventBus.subscribe(
                packageName = caller.packageName,
                events = requested,
                listener = listener,
                grantedCapabilitiesProvider = { effectiveCapabilities(caller) },
            )
        }

        override fun unsubscribe(listener: ILinkoraEventListener?) {
            if (listener != null) HostEventBus.unsubscribe(listener)
        }
    }

    private fun dispatchMethod(method: String, args: Map<String, Any?>): String = when (method) {
        "runtimes.list" -> {
            runtimeManager.refreshDiscovery()
            val list = runtimeManager.runtimes.value.values.map { inst ->
                linkedMapOf<String, Any?>(
                    "id" to inst.runtime.descriptor.id,
                    "name" to inst.runtime.descriptor.name,
                    "version" to inst.runtime.descriptor.version,
                    "kind" to inst.runtime.descriptor.kind.wireValue,
                    "packageName" to inst.runtime.packageName,
                    "trustTier" to inst.runtime.trustTier.wireValue,
                    "state" to inst.status.state.wireValue,
                    "port" to inst.status.port,
                    "pid" to inst.status.pid,
                    "rssKb" to inst.status.rssKb,
                    "message" to inst.status.message,
                )
            }
            ContractJson.stringify(linkedMapOf("ok" to true, "runtimes" to list))
        }
        "runtime.status" -> {
            val runtimeId = (args["runtimeId"] as? String)?.takeIf(String::isNotBlank)
                ?: return ContractErrorEnvelope.encode(LinkoraErrorCode.InvalidRequest, "Missing runtimeId.")
            val inst = runtimeManager.runtimes.value[runtimeId]
                ?: return ContractErrorEnvelope.encode(LinkoraErrorCode.NotFound, "Runtime '$runtimeId' not found.")
            inst.status.toJson()
        }
        "runtime.start" -> {
            val runtimeId = (args["runtimeId"] as? String)?.takeIf(String::isNotBlank)
                ?: return ContractErrorEnvelope.encode(LinkoraErrorCode.InvalidRequest, "Missing runtimeId.")
            if (runtimeId !in runtimeManager.runtimes.value) {
                return ContractErrorEnvelope.encode(LinkoraErrorCode.NotFound, "Runtime '$runtimeId' not found.")
            }
            val projectId = (args["projectId"] as? String)?.takeIf(String::isNotBlank) ?: "default"
            val entry = args["entry"] as? String
            val bindHost = (args["bindHost"] as? String)?.takeIf(String::isNotBlank) ?: "127.0.0.1"
            runtimeManager.startRuntime(runtimeId = runtimeId, projectId = projectId, entry = entry, bindHost = bindHost)
            ContractJson.stringify(linkedMapOf("ok" to true, "accepted" to true, "runtimeId" to runtimeId))
        }
        "runtime.stop" -> {
            val runtimeId = (args["runtimeId"] as? String)?.takeIf(String::isNotBlank)
                ?: return ContractErrorEnvelope.encode(LinkoraErrorCode.InvalidRequest, "Missing runtimeId.")
            if (runtimeId !in runtimeManager.runtimes.value) {
                return ContractErrorEnvelope.encode(LinkoraErrorCode.NotFound, "Runtime '$runtimeId' not found.")
            }
            runtimeManager.stopRuntime(runtimeId)
            ContractJson.stringify(linkedMapOf("ok" to true, "accepted" to true, "runtimeId" to runtimeId))
        }
        "runtime.restart" -> {
            val runtimeId = (args["runtimeId"] as? String)?.takeIf(String::isNotBlank)
                ?: return ContractErrorEnvelope.encode(LinkoraErrorCode.InvalidRequest, "Missing runtimeId.")
            if (runtimeId !in runtimeManager.runtimes.value) {
                return ContractErrorEnvelope.encode(LinkoraErrorCode.NotFound, "Runtime '$runtimeId' not found.")
            }
            runtimeManager.stopRuntime(runtimeId)
            runtimeManager.startRuntime(runtimeId)
            ContractJson.stringify(linkedMapOf("ok" to true, "accepted" to true, "runtimeId" to runtimeId))
        }
        "runtime.invoke" -> {
            val runtimeId = (args["runtimeId"] as? String)?.takeIf(String::isNotBlank)
                ?: return ContractErrorEnvelope.encode(LinkoraErrorCode.InvalidRequest, "Missing runtimeId.")
            val action = (args["action"] as? String)?.takeIf(String::isNotBlank)
                ?: return ContractErrorEnvelope.encode(LinkoraErrorCode.InvalidRequest, "Missing action.")
            if (runtimeId !in runtimeManager.runtimes.value) {
                return ContractErrorEnvelope.encode(LinkoraErrorCode.NotFound, "Runtime '$runtimeId' not found.")
            }
            @Suppress("UNCHECKED_CAST")
            val invokeArgs = (args["args"] as? Map<String, Any?>).orEmpty()
                .mapNotNull { (k, v) -> v?.let { k to it.toString() } }
                .toMap()
            runtimeManager.invokeAction(runtimeId, action, invokeArgs)
            ContractJson.stringify(linkedMapOf("ok" to true, "accepted" to true, "runtimeId" to runtimeId, "action" to action))
        }
        else -> ContractErrorEnvelope.encode(
            LinkoraErrorCode.UnsupportedMethod,
            "Host API method '$method' is not implemented in this host build yet.",
        )
    }

    private fun effectiveCapabilities(caller: CallerIdentity): Set<String> {
        if (caller.trustTier == LinkoraTrustTier.Official) {
            return LinkoraHostCapabilities.definitions.keys
        }
        return grantStore.grantedCapabilities(
            packageName = caller.packageName,
            currentSignerSha256 = caller.signerSha256,
            currentTrustTier = caller.trustTier,
        )
    }

    private fun checkRateLimit(uid: Int): Boolean {
        val now = System.currentTimeMillis()
        val queue = rateWindowByUid.computeIfAbsent(uid) { ArrayDeque() }
        synchronized(queue) {
            while (queue.isNotEmpty() && now - queue.first() > RATE_WINDOW_MS) {
                queue.removeFirst()
            }
            if (queue.size >= MAX_CALLS_PER_WINDOW) return false
            queue.addLast(now)
            return true
        }
    }

    private fun resolveCaller(): CallerIdentity? {
        val uid = Binder.getCallingUid()
        val pm = packageManager
        val pkg = pm.getPackagesForUid(uid)?.firstOrNull() ?: return null
        val signer = readSignerSha256(pm, pkg) ?: return null
        val tier = if (signer.equals(RuntimeRegistry.OFFICIAL_RELEASE_SIGNER, ignoreCase = true)) {
            LinkoraTrustTier.Official
        } else {
            LinkoraTrustTier.Unlisted
        }
        return CallerIdentity(uid = uid, packageName = pkg, signerSha256 = signer, trustTier = tier)
    }

    @Suppress("DEPRECATION")
    private fun readSignerSha256(pm: PackageManager, packageName: String): String? {
        val info = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
            }
        }.getOrNull() ?: return null
        val sig = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo ?: return null
            if (signingInfo.hasMultipleSigners()) signingInfo.apkContentsSigners.firstOrNull()
            else signingInfo.signingCertificateHistory.firstOrNull()
        } else {
            info.signatures?.firstOrNull()
        } ?: return null
        return MessageDigest.getInstance("SHA-256")
            .digest(sig.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val RATE_WINDOW_MS = 10_000L
        private const val MAX_CALLS_PER_WINDOW = 60

        private val SUPPORTED_METHODS = setOf(
            "runtimes.list",
            "runtime.status",
            "runtime.start",
            "runtime.stop",
            "runtime.restart",
            "runtime.invoke",
        )
    }
}
