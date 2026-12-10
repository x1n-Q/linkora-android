package top.linkora.mobile.platform.host

import android.content.Context
import top.linkora.module.contract.ContractJson
import top.linkora.module.contract.LinkoraTrustTier

data class ModuleGrant(
    val moduleId: String,
    val packageName: String,
    val signerSha256: String,
    val versionCode: Long,
    val trustTier: LinkoraTrustTier,
    val capabilities: Set<String>,
    val grantedAtEpochMs: Long,
)

/**
 * Persists per-extension capability grants and enforces re-approval rules:
 * - Signer certificate change invalidates the grant.
 * - Downgrading to a lower trust tier invalidates the grant.
 * - Requesting capabilities beyond the granted set requires explicit approval.
 */
class GrantStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun grant(
        moduleId: String,
        packageName: String,
        signerSha256: String,
        versionCode: Long,
        trustTier: LinkoraTrustTier,
        capabilities: Set<String>,
    ): ModuleGrant {
        val record = ModuleGrant(
            moduleId = moduleId,
            packageName = packageName,
            signerSha256 = signerSha256.lowercase(),
            versionCode = versionCode,
            trustTier = trustTier,
            capabilities = capabilities.toSet(),
            grantedAtEpochMs = System.currentTimeMillis(),
        )
        prefs.edit().putString(keyFor(packageName), encode(record)).apply()
        return record
    }

    @Synchronized
    fun get(packageName: String): ModuleGrant? {
        val raw = prefs.getString(keyFor(packageName), null) ?: return null
        return runCatching { decode(raw) }.getOrNull()
    }

    @Synchronized
    fun listAll(): List<ModuleGrant> =
        prefs.all.entries
            .filter { it.key.startsWith(KEY_PREFIX) }
            .mapNotNull { (_, value) -> (value as? String)?.let { runCatching { decode(it) }.getOrNull() } }
            .sortedBy { it.moduleId }

    @Synchronized
    fun isGranted(
        packageName: String,
        currentSignerSha256: String,
        currentTrustTier: LinkoraTrustTier,
        capability: String,
    ): Boolean {
        val record = get(packageName) ?: return false
        if (!record.signerSha256.equals(currentSignerSha256, ignoreCase = true)) return false
        // Lower tier has higher ordinal (Official=0, Verified=1, Community=2, Unlisted=3)
        if (currentTrustTier.ordinal > record.trustTier.ordinal) return false
        return capability in record.capabilities
    }

    @Synchronized
    fun grantedCapabilities(
        packageName: String,
        currentSignerSha256: String,
        currentTrustTier: LinkoraTrustTier,
    ): Set<String> {
        val record = get(packageName) ?: return emptySet()
        if (!record.signerSha256.equals(currentSignerSha256, ignoreCase = true)) return emptySet()
        if (currentTrustTier.ordinal > record.trustTier.ordinal) return emptySet()
        return record.capabilities
    }

    @Synchronized
    fun revokeCapability(packageName: String, capability: String): ModuleGrant? {
        val existing = get(packageName) ?: return null
        val updated = existing.copy(capabilities = existing.capabilities - capability)
        if (updated.capabilities.isEmpty()) {
            prefs.edit().remove(keyFor(packageName)).apply()
            return null
        }
        prefs.edit().putString(keyFor(packageName), encode(updated)).apply()
        return updated
    }

    @Synchronized
    fun revokeAll(packageName: String) {
        prefs.edit().remove(keyFor(packageName)).apply()
    }

    private fun keyFor(packageName: String): String = "$KEY_PREFIX$packageName"

    companion object {
        private const val PREFS_NAME = "linkora_extension_grants"
        private const val KEY_PREFIX = "grant:"

        internal fun encode(grant: ModuleGrant): String = ContractJson.stringify(
            linkedMapOf(
                "moduleId" to grant.moduleId,
                "packageName" to grant.packageName,
                "signerSha256" to grant.signerSha256,
                "versionCode" to grant.versionCode,
                "trustTier" to grant.trustTier.wireValue,
                "capabilities" to grant.capabilities.sorted(),
                "grantedAtEpochMs" to grant.grantedAtEpochMs,
            ),
        )

        internal fun decode(raw: String): ModuleGrant {
            val obj = ContractJson.parseObject(raw)
            @Suppress("UNCHECKED_CAST")
            val caps = (obj["capabilities"] as? List<Any?>).orEmpty().mapNotNull { it as? String }.toSet()
            return ModuleGrant(
                moduleId = obj["moduleId"] as String,
                packageName = obj["packageName"] as String,
                signerSha256 = obj["signerSha256"] as String,
                versionCode = (obj["versionCode"] as? Number)?.toLong() ?: 0L,
                trustTier = LinkoraTrustTier.fromWire(obj["trustTier"] as? String ?: "unlisted"),
                capabilities = caps,
                grantedAtEpochMs = (obj["grantedAtEpochMs"] as? Number)?.toLong() ?: 0L,
            )
        }
    }
}
