package top.linkora.mobile.marketplace

import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Environment
import android.os.Build
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import top.linkora.module.contract.LinkoraPlatformContract

data class DiscoveredMarketplaceProvider(
    val id: String,
    val name: String,
    val packageName: String,
    val version: String,
    val type: MarketplaceModuleType,
    val openAction: String?,
    val summary: String,
    val capabilities: List<String> = emptyList(),
)

sealed interface MarketplaceInstallEvent {
    data class Ready(val listing: MarketplaceListing) : MarketplaceInstallEvent
    data class Failed(val message: String) : MarketplaceInstallEvent
}

sealed interface MarketplaceUiState {
    data object Loading : MarketplaceUiState
    data class Ready(
        val catalog: MarketplaceCatalog,
        val discoveredProviders: List<DiscoveredMarketplaceProvider>,
        val remoteCatalogWarning: String? = null,
    ) : MarketplaceUiState
    data class Failed(val message: String) : MarketplaceUiState
}

class MarketplaceViewModel(application: Application) : AndroidViewModel(application) {
    private val _state = MutableStateFlow<MarketplaceUiState>(MarketplaceUiState.Loading)
    val state = _state.asStateFlow()
    private val _installingIds = MutableStateFlow<Set<String>>(emptySet())
    val installingIds = _installingIds.asStateFlow()
    private val _installEvents = Channel<MarketplaceInstallEvent>(Channel.BUFFERED)
    val installEvents = _installEvents.receiveAsFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            _state.value = withContext(Dispatchers.IO) {
                runCatching {
                    val (catalog, warning) = loadCatalogWithWarning()
                    MarketplaceUiState.Ready(
                        catalog = catalog,
                        discoveredProviders = discoverProviders(),
                        remoteCatalogWarning = warning,
                    )
                }.getOrElse { error ->
                    MarketplaceUiState.Failed(error.message ?: "Marketplace catalog is unavailable.")
                }
            }
        }
    }

    fun install(listing: MarketplaceListing) {
        val distribution = listing.distribution ?: return
        if (!listing.published || listing.packageName.isNullOrBlank()) return
        if (listing.id in _installingIds.value) return
        _installingIds.value = _installingIds.value + listing.id
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val archive = downloadArchive(listing, distribution.sizeBytes)
                    MarketplacePackageVerifier.verify(getApplication(), archive, listing)
                    archive
                }
            }.onSuccess {
                _installEvents.trySend(MarketplaceInstallEvent.Ready(listing))
            }.onFailure { error ->
                _installEvents.trySend(
                    MarketplaceInstallEvent.Failed(
                        error.message ?: "The module APK could not be verified.",
                    ),
                )
            }
            _installingIds.value = _installingIds.value - listing.id
        }
    }

    fun createInstallIntent(listing: MarketplaceListing): Intent? {
        val archive = installerFile(listing)
        return runCatching {
            MarketplacePackageVerifier.verify(getApplication(), archive, listing)
            val uri = FileProvider.getUriForFile(
                getApplication(),
                "${getApplication<Application>().packageName}.runtime-files",
                archive,
            )
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, APK_MIME_TYPE)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }.getOrElse { error ->
            _installEvents.trySend(
                MarketplaceInstallEvent.Failed(
                    error.message ?: "The module installer is invalid.",
                ),
            )
            null
        }
    }

    fun removeInstaller(listing: MarketplaceListing) {
        installerFile(listing).delete()
    }

    private fun loadCatalogWithWarning(): Pair<MarketplaceCatalog, String?> {
        val bundled = getApplication<Application>().assets
            .open("marketplace/catalog-v1.json")
            .bufferedReader()
            .use { MarketplaceCatalogParser.parse(it.readText()) }
        val communityResult = runCatching { loadCommunityCatalog() }
        val community = communityResult.getOrNull()
            ?: return bundled to "Showing offline catalog (community registry unavailable)."
        return mergeCatalogs(bundled, community) to null
    }

    private fun loadCommunityCatalog(): MarketplaceCatalog {
        val connection = (URL(COMMUNITY_CATALOG_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = CATALOG_TIMEOUT_MS
            readTimeout = CATALOG_TIMEOUT_MS
            requestMethod = "GET"
            useCaches = false
            setRequestProperty("Cache-Control", "no-cache")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "LinkoraMarketplace/1")
        }
        return try {
            check(connection.responseCode == HttpURLConnection.HTTP_OK) {
                "Community catalog HTTP ${connection.responseCode}"
            }
            val contentLength = connection.contentLengthLong
            check(contentLength <= MAX_CATALOG_BYTES || contentLength < 0L) {
                "Community catalog is too large"
            }
            val raw = connection.inputStream.use { input -> input.readBounded(MAX_CATALOG_BYTES) }
            MarketplaceCatalogParser.parseLenient(raw.toString(Charsets.UTF_8))
        } finally {
            connection.disconnect()
        }
    }

    private fun mergeCatalogs(
        bundled: MarketplaceCatalog,
        community: MarketplaceCatalog,
    ): MarketplaceCatalog {
        // Official and reviewed entries are owned by the signed host build.
        // Community entries may be refreshed from the registry so an installed
        // app can discover a newer real release without a host update.
        val modules = bundled.modules.associateBy { it.id }.toMutableMap()
        community.modules.forEach { remote ->
            val local = modules[remote.id]
            if (local == null || local.trust in COMMUNITY_TRUSTS) {
                modules[remote.id] = remote
            }
        }
        return bundled.copy(
            generatedAt = maxOf(bundled.generatedAt, community.generatedAt),
            modules = modules.values.toList(),
        )
    }

    private fun java.io.InputStream.readBounded(limit: Long): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var total = 0L
        while (true) {
            val read = read(buffer)
            if (read < 0) break
            total += read
            check(total <= limit) { "Community catalog is too large" }
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    private fun discoverProviders(): List<DiscoveredMarketplaceProvider> = buildList {
        addAll(query(LinkoraPlatformContract.RUNTIME_DISCOVERY_ACTION, MarketplaceModuleType.Runtime))
        addAll(query(LinkoraPlatformContract.EXTENSION_DISCOVERY_ACTION, MarketplaceModuleType.Extension))
    }.distinctBy { it.packageName to it.id }.sortedBy { it.name.lowercase() }

    @Suppress("DEPRECATION")
    private fun query(
        action: String,
        type: MarketplaceModuleType,
    ): List<DiscoveredMarketplaceProvider> {
        val manager = getApplication<Application>().packageManager
        val flags = PackageManager.GET_META_DATA.toLong()
        val services = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            manager.queryIntentServices(Intent(action), PackageManager.ResolveInfoFlags.of(flags))
        } else {
            manager.queryIntentServices(Intent(action), flags.toInt())
        }
        return services.mapNotNull { result ->
            val service = result.serviceInfo ?: return@mapNotNull null
            val metadata = service.metaData ?: return@mapNotNull null
            val id = metadata.getString(LinkoraPlatformContract.META_ID)
                ?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            DiscoveredMarketplaceProvider(
                id = id,
                name = metadata.getString(LinkoraPlatformContract.META_NAME)
                    ?.takeIf(String::isNotBlank) ?: id,
                packageName = service.packageName,
                version = metadata.getString(LinkoraPlatformContract.META_VERSION).orEmpty(),
                type = type,
                openAction = metadata.getString(LinkoraPlatformContract.META_OPEN_ACTION)
                    ?.takeIf(String::isNotBlank),
                summary = metadata.getString(LinkoraPlatformContract.META_SUMMARY)
                    ?.takeIf(String::isNotBlank)
                    .orEmpty(),
                capabilities = metadata.getString(LinkoraPlatformContract.META_PROVIDES)
                    .orEmpty()
                    .split(',')
                    .map(String::trim)
                    .filter(String::isNotEmpty),
            )
        }
    }

    private fun downloadArchive(
        listing: MarketplaceListing,
        expectedSize: Long?,
    ): File {
        val distribution = checkNotNull(listing.distribution)
        val base = getApplication<Application>().getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: getApplication<Application>().filesDir
        val directory = File(base, "marketplace").apply {
            check(mkdirs() || isDirectory) { "Marketplace storage is unavailable." }
        }
        val destination = File(
            directory,
            "${listing.id.replace(Regex("[^A-Za-z0-9._-]"), "_")}-${listing.versionCode}.apk",
        )
        if (destination.exists()) check(destination.delete()) { "The old module installer could not be replaced." }

        val connection = (URL(distribution.url).openConnection() as HttpURLConnection).apply {
            connectTimeout = DOWNLOAD_TIMEOUT_MS
            readTimeout = DOWNLOAD_TIMEOUT_MS
            requestMethod = "GET"
            setRequestProperty("Accept", APK_MIME_TYPE)
            setRequestProperty("User-Agent", "LinkoraMarketplace/1")
        }
        try {
            check(connection.responseCode == HttpURLConnection.HTTP_OK) {
                "Module download HTTP ${connection.responseCode}"
            }
            val reportedSize = connection.contentLengthLong
            check(reportedSize <= MAX_APK_BYTES || reportedSize < 0L) {
                "Module APK is too large."
            }
            if (expectedSize != null && reportedSize >= 0L) {
                check(reportedSize == expectedSize) { "Module APK size does not match the catalog." }
            }
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            connection.inputStream.use { input ->
                FileOutputStream(destination).use { output ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        total += read
                        check(total <= MAX_APK_BYTES) { "Module APK is too large." }
                        digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                    }
                }
            }
            check(expectedSize == null || total == expectedSize) {
                "Downloaded module size does not match the catalog."
            }
            val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
            check(actualHash == distribution.sha256) { "Module APK digest does not match the catalog." }
            return destination
        } catch (error: Throwable) {
            destination.delete()
            throw error
        } finally {
            connection.disconnect()
        }
    }

    private fun installerFile(listing: MarketplaceListing): File {
        val base = getApplication<Application>().getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: getApplication<Application>().filesDir
        return File(
            File(base, "marketplace"),
            "${listing.id.replace(Regex("[^A-Za-z0-9._-]"), "_")}-${listing.versionCode}.apk",
        )
    }

    private companion object {
        val COMMUNITY_TRUSTS = setOf(MarketplaceTrust.Community, MarketplaceTrust.Unverified)
        const val COMMUNITY_CATALOG_URL =
            "https://github.com/x1n-Q/linkora-module-registry/raw/refs/heads/main/catalog/catalog-v1.json"
        const val CATALOG_TIMEOUT_MS = 4_000
        const val MAX_CATALOG_BYTES = 512 * 1024L
        const val MAX_APK_BYTES = 128 * 1024 * 1024L
        const val DOWNLOAD_TIMEOUT_MS = 30_000
        const val APK_MIME_TYPE = "application/vnd.android.package-archive"
    }
}
