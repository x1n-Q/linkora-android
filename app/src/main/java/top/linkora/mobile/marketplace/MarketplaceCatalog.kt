package top.linkora.mobile.marketplace

import android.os.Build
import java.net.URI
import org.json.JSONArray
import org.json.JSONObject

enum class MarketplaceModuleType(val wireValue: String) {
    Runtime("runtime"),
    Extension("extension");

    companion object {
        fun fromWire(value: String): MarketplaceModuleType = entries.firstOrNull {
            it.wireValue == value
        } ?: throw MarketplaceFormatException("Unknown module type: $value")
    }
}

enum class MarketplaceTrust(val label: String) {
    Official("Linkora Official"),
    Reviewed("Linkora Reviewed"),
    Community("Community"),
    Unverified("Unverified");

    companion object {
        fun fromWire(value: String): MarketplaceTrust = entries.firstOrNull {
            it.name.equals(value, ignoreCase = true)
        } ?: throw MarketplaceFormatException("Unknown trust level: $value")
    }
}

data class MarketplaceDistribution(
    val format: String,
    val url: String,
    val sha256: String,
    val signerSha256: String,
    val sizeBytes: Long?,
)

data class MarketplaceSource(
    val repository: String,
    val license: String,
)

data class MarketplaceContributor(
    val id: String,
    val name: String,
    val profileUrl: String?,
)

data class MarketplaceListing(
    val id: String,
    val name: String,
    val type: MarketplaceModuleType,
    val packageName: String?,
    val openAction: String?,
    val iconUrl: String?,
    val publisher: String,
    val trust: MarketplaceTrust,
    val version: String,
    val versionCode: Long,
    val contractVersion: Int,
    val minSdk: Int,
    val architectures: Set<String>,
    val capabilities: Set<String>,
    val dependencies: Set<String>,
    val summary: String,
    val description: String,
    val featured: Boolean,
    val published: Boolean,
    val distribution: MarketplaceDistribution?,
    val source: MarketplaceSource,
    val contributors: List<MarketplaceContributor>,
)

data class MarketplaceCatalog(
    val schemaVersion: Int,
    val generatedAt: String,
    val modules: List<MarketplaceListing>,
)

data class MarketplaceCompatibility(
    val compatible: Boolean,
    val reason: String,
)

class MarketplaceFormatException(message: String) : Exception(message)

object MarketplaceCatalogParser {
    private val idPattern = Regex("[a-z][a-z0-9]*(?:[.-][a-z0-9]+)+")
    private val capabilityPattern = Regex("[a-z][a-z0-9]*(?:[.-][a-z0-9]+)+")
    private val sha256Pattern = Regex("[a-f0-9]{64}")
    private val packagePattern = Regex("[a-zA-Z][a-zA-Z0-9_]*(?:\\.[a-zA-Z][a-zA-Z0-9_]*)+")
    private val actionPattern = Regex("[a-zA-Z][a-zA-Z0-9_.-]+")

    fun parse(raw: String): MarketplaceCatalog = parseInternal(raw, skipInvalidEntries = false)

    fun parseLenient(raw: String): MarketplaceCatalog = parseInternal(raw, skipInvalidEntries = true)

    private fun parseInternal(raw: String, skipInvalidEntries: Boolean): MarketplaceCatalog {
        val root = JSONObject(raw)
        val schemaVersion = root.requiredInt("schemaVersion")
        if (schemaVersion != 1) throw MarketplaceFormatException(
            "Unsupported marketplace schema: $schemaVersion",
        )
        val objects = root.requiredArray("modules").objects()
        val modules = if (skipInvalidEntries) {
            objects.mapNotNull { entry -> runCatching { parseListing(entry) }.getOrNull() }
        } else {
            objects.map(::parseListing)
        }
        val duplicate = modules.groupBy { it.id }.entries.firstOrNull { it.value.size > 1 }
        if (duplicate != null) throw MarketplaceFormatException(
            "Duplicate marketplace module ID: ${duplicate.key}",
        )
        return MarketplaceCatalog(
            schemaVersion = schemaVersion,
            generatedAt = root.requiredString("generatedAt"),
            modules = modules,
        )
    }

    private fun parseListing(json: JSONObject): MarketplaceListing {
        val id = json.requiredString("id")
        if (!idPattern.matches(id)) throw MarketplaceFormatException("Invalid module ID: $id")
        val published = json.optBoolean("published", true)
        val distribution = json.optJSONObject("distribution")?.let(::parseDistribution)
        if (published && distribution == null) throw MarketplaceFormatException(
            "Published module $id has no distribution.",
        )
        val architectures = json.requiredArray("architectures").strings().toSet()
        if (architectures.isEmpty()) throw MarketplaceFormatException(
            "Module $id has no supported architecture.",
        )
        val capabilities = json.requiredArray("capabilities").strings().toSet()
        if (!capabilities.all(capabilityPattern::matches)) throw MarketplaceFormatException(
            "Module $id has an invalid capability.",
        )
        val contributors = json.optJSONArray("contributors")?.objects()?.map(::parseContributor).orEmpty()
        if (contributors.size > 32) throw MarketplaceFormatException(
            "Module $id has too many contributors.",
        )
        return MarketplaceListing(
            id = id,
            name = json.requiredString("name"),
            type = MarketplaceModuleType.fromWire(json.requiredString("type")),
            packageName = json.optString("packageName")
                .takeIf(String::isNotBlank)
                ?.also { packageNameValue ->
                    if (!packagePattern.matches(packageNameValue)) {
                        throw MarketplaceFormatException("Invalid Android package name for $id")
                    }
                },
            openAction = json.optString("openAction")
                .takeIf(String::isNotBlank)
                ?.also { action ->
                    if (!actionPattern.matches(action)) {
                        throw MarketplaceFormatException("Invalid extension open action for $id")
                    }
                },
            iconUrl = json.optString("iconUrl")
                .takeIf(String::isNotBlank)
                ?.also { iconUrlValue ->
                    if (iconUrlValue.length > 2048) {
                        throw MarketplaceFormatException("Marketplace icon URL is too long for $id")
                    }
                    val uri = runCatching { URI(iconUrlValue) }.getOrNull()
                    if (uri?.scheme != "https" || uri.host.isNullOrBlank()) {
                        throw MarketplaceFormatException("Invalid marketplace icon URL for $id")
                    }
                },
            publisher = json.requiredString("publisher"),
            trust = MarketplaceTrust.fromWire(json.requiredString("trust")),
            version = json.requiredString("version"),
            versionCode = json.requiredLong("versionCode").also {
                if (it < 1L) throw MarketplaceFormatException("Invalid version code for $id")
            },
            contractVersion = json.requiredInt("contractVersion").also {
                if (it < 1) throw MarketplaceFormatException("Invalid contract version for $id")
            },
            minSdk = json.requiredInt("minSdk").also {
                if (it < 1) throw MarketplaceFormatException("Invalid minSdk for $id")
            },
            architectures = architectures,
            capabilities = capabilities,
            dependencies = json.optJSONArray("dependencies")?.strings()?.toSet().orEmpty(),
            summary = json.requiredString("summary"),
            description = json.requiredString("description"),
            featured = json.optBoolean("featured", false),
            published = published,
            distribution = distribution,
            source = parseSource(json.requiredObject("source"), published),
            contributors = contributors,
        )
    }

    private fun parseContributor(json: JSONObject): MarketplaceContributor {
        val profileUrl = json.optString("profileUrl")
            .takeIf(String::isNotBlank)
            ?.also { value ->
                val uri = runCatching { URI(value) }.getOrNull()
                if (uri?.scheme != "https" || uri.host.isNullOrBlank()) {
                    throw MarketplaceFormatException("Invalid contributor profile URL")
                }
            }
        return MarketplaceContributor(
            id = json.requiredString("id"),
            name = json.requiredString("name"),
            profileUrl = profileUrl,
        )
    }

    private fun parseDistribution(json: JSONObject): MarketplaceDistribution {
        val format = json.requiredString("format")
        if (format != "apk") throw MarketplaceFormatException("Only APK distributions are supported.")
        val url = json.requiredHttpsUrl("url")
        val sha256 = json.requiredSha256("sha256")
        val signer = json.requiredSha256("signerSha256")
        return MarketplaceDistribution(
            format = format,
            url = url,
            sha256 = sha256,
            signerSha256 = signer,
            sizeBytes = json.optLong("sizeBytes").takeIf { it > 0L },
        )
    }

    private fun parseSource(json: JSONObject, published: Boolean): MarketplaceSource = MarketplaceSource(
        repository = json.requiredHttpsUrl("repository"),
        license = if (published) {
            json.requiredString("license")
        } else {
            json.optString("license").ifBlank { "Not specified" }
        },
    )

    private fun JSONObject.requiredString(key: String): String = optString(key)
        .takeIf(String::isNotBlank)
        ?: throw MarketplaceFormatException("Missing marketplace field: $key")

    private fun JSONObject.requiredInt(key: String): Int = if (has(key)) getInt(key) else {
        throw MarketplaceFormatException("Missing marketplace field: $key")
    }

    private fun JSONObject.requiredLong(key: String): Long = if (has(key)) getLong(key) else {
        throw MarketplaceFormatException("Missing marketplace field: $key")
    }

    private fun JSONObject.requiredArray(key: String): JSONArray = optJSONArray(key)
        ?: throw MarketplaceFormatException("Missing marketplace array: $key")

    private fun JSONObject.requiredObject(key: String): JSONObject = optJSONObject(key)
        ?: throw MarketplaceFormatException("Missing marketplace object: $key")

    private fun JSONObject.requiredHttpsUrl(key: String): String = requiredString(key).also { value ->
        val uri = runCatching { URI(value) }.getOrNull()
        if (uri?.scheme != "https" || uri.host.isNullOrBlank()) {
            throw MarketplaceFormatException("Invalid HTTPS URL: $key")
        }
    }

    private fun JSONObject.requiredSha256(key: String): String = requiredString(key).also { value ->
        if (!sha256Pattern.matches(value)) throw MarketplaceFormatException("Invalid SHA-256: $key")
    }

    private fun JSONArray.strings(): List<String> = buildList {
        for (index in 0 until length()) {
            val value = optString(index).takeIf(String::isNotBlank)
                ?: throw MarketplaceFormatException("Marketplace array contains an empty value.")
            add(value)
        }
    }

    private fun JSONArray.objects(): List<JSONObject> = buildList {
        for (index in 0 until length()) {
            add(optJSONObject(index) ?: throw MarketplaceFormatException(
                "Marketplace modules must be objects.",
            ))
        }
    }
}

object MarketplaceCompatibilityPolicy {
    fun evaluate(
        listing: MarketplaceListing,
        sdk: Int = Build.VERSION.SDK_INT,
        supportedAbis: Set<String> = Build.SUPPORTED_ABIS.toSet(),
        supportedContracts: Set<Int> = setOf(1, 2),
    ): MarketplaceCompatibility = when {
        sdk < listing.minSdk -> MarketplaceCompatibility(
            false,
            "Requires Android API ${listing.minSdk} or newer.",
        )
        listing.architectures.intersect(supportedAbis).isEmpty() -> MarketplaceCompatibility(
            false,
            "No build is available for this device architecture.",
        )
        listing.contractVersion !in supportedContracts -> MarketplaceCompatibility(
            false,
            "Requires module contract v${listing.contractVersion}.",
        )
        else -> MarketplaceCompatibility(true, "Compatible with this device.")
    }
}
