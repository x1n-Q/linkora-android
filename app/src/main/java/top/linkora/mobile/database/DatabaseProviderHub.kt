package top.linkora.mobile.database

import android.os.Build
import top.linkora.mobile.mariadb.MariaDbRuntimePhase
import top.linkora.mobile.mariadb.MariaDbRuntimeState
import top.linkora.mobile.marketplace.DiscoveredMarketplaceProvider
import top.linkora.mobile.marketplace.MarketplaceCatalog
import top.linkora.mobile.marketplace.MarketplaceCompatibilityPolicy
import top.linkora.mobile.marketplace.MarketplaceListing
import top.linkora.mobile.runtime.RuntimePackInspection
import top.linkora.mobile.runtime.RuntimePackState

enum class DatabaseModelKind(val label: String) {
    ProjectFile("Project database file"),
    RelationalServer("Relational SQL server"),
    KeyValueServer("Key-value server"),
}

data class DatabaseModelGuide(
    val title: String,
    val modelLabel: String,
    val summary: String,
    val availableNow: Boolean,
)

data class DatabaseProviderCard(
    val id: String,
    val displayName: String,
    val packageName: String,
    val version: String,
    val model: DatabaseModelKind,
    val packState: RuntimePackState,
    val statusSummary: String,
    val capabilitiesSummary: String,
    val isServerRunning: Boolean = false,
    val openAction: String? = null,
) {
    val isReady: Boolean
        get() = packState == RuntimePackState.Ready

    val isDiagnostic: Boolean
        get() = packState == RuntimePackState.Invalid || packState == RuntimePackState.Incompatible
}

data class DatabaseMarketplaceSuggestion(
    val listing: MarketplaceListing,
    val model: DatabaseModelKind,
    val compatibilitySummary: String,
    val isInstalled: Boolean,
)

data class DatabaseHubSnapshot(
    val readyProviders: List<DatabaseProviderCard>,
    val diagnosticProviders: List<DatabaseProviderCard>,
    val missingProviders: List<DatabaseProviderCard>,
    val marketplaceSuggestions: List<DatabaseMarketplaceSuggestion>,
    val modelGuides: List<DatabaseModelGuide>,
    val driverSeparationNote: String,
) {
    val isEmptyState: Boolean
        get() = readyProviders.isEmpty()
}

object DatabaseProviderHub {
    const val PROVIDER_SQLITE = "sqlite"
    const val PROVIDER_MARIADB = "mariadb"
    const val PROVIDER_VALKEY = "valkey"

    const val DRIVER_SEPARATION_NOTE =
        "PHP and Node.js database libraries (such as PDO drivers, sqlite3, pg, or Redis/Valkey clients) " +
            "connect your app code to a database. They are separate from standalone database modules."

    val modelGuides: List<DatabaseModelGuide> = listOf(
        DatabaseModelGuide(
            title = "SQLite",
            modelLabel = DatabaseModelKind.ProjectFile.label,
            summary = "Project-scoped .db/.sqlite files stored inside your project folder. " +
                "No background server or open port is needed.",
            availableNow = true,
        ),
        DatabaseModelGuide(
            title = "MariaDB",
            modelLabel = DatabaseModelKind.RelationalServer.label,
            summary = "Local relational SQL server with manual start/stop lifecycle, " +
                "credentials, databases, tables, and SQL queries.",
            availableNow = true,
        ),
        DatabaseModelGuide(
            title = "PostgreSQL",
            modelLabel = DatabaseModelKind.RelationalServer.label,
            summary = "Relational SQL server with its own server lifecycle, roles, schemas, and SQL. " +
                "Shown only once a verified runtime module is installed and validated.",
            availableNow = false,
        ),
        DatabaseModelGuide(
            title = "Valkey",
            modelLabel = DatabaseModelKind.KeyValueServer.label,
            summary = "In-memory key-value server with keys, values, expiry (TTL), and memory controls " +
                "rather than SQL tables. Shown only once a verified runtime module is installed and validated.",
            availableNow = false,
        ),
    )

    fun isDatabaseMarketplaceListing(listing: MarketplaceListing): Boolean {
        if (!listing.published || listing.distribution == null) return false
        if (listing.trust != top.linkora.mobile.marketplace.MarketplaceTrust.Official &&
            listing.trust != top.linkora.mobile.marketplace.MarketplaceTrust.Reviewed
        ) {
            return false
        }
        return listing.capabilities.any { capability ->
            capability.startsWith("database.") ||
                capability.startsWith("cache.") ||
                capability.startsWith("kv.")
        }
    }

    fun inferModelKind(listing: MarketplaceListing): DatabaseModelKind = when {
        listing.capabilities.any { it.contains("sqlite") } -> DatabaseModelKind.ProjectFile
        listing.capabilities.any {
            it.startsWith("cache.") || it.startsWith("kv.") || it.contains("valkey") || it.contains("redis")
        } -> DatabaseModelKind.KeyValueServer
        else -> DatabaseModelKind.RelationalServer
    }

    fun build(
        sqliteInspection: RuntimePackInspection,
        mariaDbInspection: RuntimePackInspection,
        mariaDbRuntimeState: MariaDbRuntimeState,
        catalog: MarketplaceCatalog?,
        installedPackageNames: Set<String> = emptySet(),
        discoveredProviders: List<DiscoveredMarketplaceProvider> = emptyList(),
        sdk: Int = Build.VERSION.SDK_INT,
        supportedAbis: Set<String> = Build.SUPPORTED_ABIS.toSet(),
        valkeyInspection: RuntimePackInspection? = null,
        valkeyRuntimeState: top.linkora.mobile.valkey.ValkeyRuntimeState = top.linkora.mobile.valkey.ValkeyRuntimeState(),
    ): DatabaseHubSnapshot {
        val sqliteCard = DatabaseProviderCard(
            id = PROVIDER_SQLITE,
            displayName = "SQLite",
            packageName = sqliteInspection.spec.packageName,
            version = sqliteInspection.spec.runtimeVersion,
            model = DatabaseModelKind.ProjectFile,
            packState = sqliteInspection.state,
            statusSummary = when (sqliteInspection.state) {
                RuntimePackState.Ready -> "Ready · Project-scoped files (no server needed)"
                else -> sqliteInspection.message
            },
            capabilitiesSummary = "Project files · Tables & rows · SQL · .sql & .db import · Verified backups",
            isServerRunning = false,
        )

        val mariaDbRunning = mariaDbRuntimeState.isRunning
        val mariaDbStatus = when (mariaDbInspection.state) {
            RuntimePackState.Ready -> when (mariaDbRuntimeState.phase) {
                MariaDbRuntimePhase.Running -> {
                    val port = mariaDbRuntimeState.credentials?.port ?: 3307
                    "Running locally on 127.0.0.1:$port"
                }
                MariaDbRuntimePhase.Preparing -> "Preparing local MariaDB server..."
                MariaDbRuntimePhase.Starting -> "Starting local MariaDB server..."
                MariaDbRuntimePhase.Stopping -> "Stopping local MariaDB server..."
                MariaDbRuntimePhase.Error -> mariaDbRuntimeState.message
                MariaDbRuntimePhase.Idle -> "Installed & verified · Stopped (manual start required)"
            }
            else -> mariaDbInspection.message
        }
        val mariaDbCard = DatabaseProviderCard(
            id = PROVIDER_MARIADB,
            displayName = "MariaDB",
            packageName = mariaDbInspection.spec.packageName,
            version = mariaDbInspection.spec.runtimeVersion,
            model = DatabaseModelKind.RelationalServer,
            packState = mariaDbInspection.state,
            statusSummary = mariaDbStatus,
            capabilitiesSummary = "Local SQL server · Manual start/stop · Tables & SQL · Additive .sql import",
            isServerRunning = mariaDbRunning,
        )

        val valkeyCard = valkeyInspection?.let { inspection ->
            val valkeyStatus = when (inspection.state) {
                RuntimePackState.Ready -> when (valkeyRuntimeState.phase) {
                    top.linkora.mobile.valkey.ValkeyRuntimePhase.Running ->
                        "Running locally on ${valkeyRuntimeState.endpoint}"
                    top.linkora.mobile.valkey.ValkeyRuntimePhase.Preparing -> "Preparing local Valkey server..."
                    top.linkora.mobile.valkey.ValkeyRuntimePhase.Starting -> "Starting local Valkey server..."
                    top.linkora.mobile.valkey.ValkeyRuntimePhase.Stopping -> "Stopping local Valkey server..."
                    top.linkora.mobile.valkey.ValkeyRuntimePhase.Error -> valkeyRuntimeState.message
                    top.linkora.mobile.valkey.ValkeyRuntimePhase.Idle ->
                        "Installed & verified · Stopped (manual start required)"
                }
                else -> inspection.message
            }
            DatabaseProviderCard(
                id = PROVIDER_VALKEY,
                displayName = "Valkey",
                packageName = inspection.spec.packageName,
                version = inspection.spec.runtimeVersion,
                model = DatabaseModelKind.KeyValueServer,
                packState = inspection.state,
                statusSummary = valkeyStatus,
                capabilitiesSummary = "In-memory key-value · Redis-compatible · Keys, TTL & RESP2 console",
                isServerRunning = valkeyRuntimeState.isRunning,
            )
        }

        val builtInProviders = listOfNotNull(sqliteCard, mariaDbCard, valkeyCard)
        val builtInPackages = builtInProviders.mapTo(mutableSetOf()) { it.packageName }
        val dynamicCards = discoveredProviders
            .filter { provider ->
                provider.packageName !in builtInPackages &&
                    provider.capabilities.any { cap ->
                        cap.startsWith("database.") ||
                            cap.startsWith("cache.") ||
                            cap.startsWith("kv.")
                    }
            }
            .map { provider ->
                val model = when {
                    provider.capabilities.any { it.contains("sqlite") } -> DatabaseModelKind.ProjectFile
                    provider.capabilities.any {
                        it.startsWith("cache.") || it.startsWith("kv.") || it.contains("valkey") || it.contains("redis")
                    } -> DatabaseModelKind.KeyValueServer
                    else -> DatabaseModelKind.RelationalServer
                }
                DatabaseProviderCard(
                    id = provider.id,
                    displayName = provider.name.removeSuffix(" Runtime"),
                    packageName = provider.packageName,
                    version = provider.version.ifBlank { "v2" },
                    model = model,
                    packState = RuntimePackState.Ready,
                    statusSummary = provider.summary.ifBlank { "Installed v2 database runtime" },
                    capabilitiesSummary = provider.capabilities.joinToString(" · "),
                    isServerRunning = false,
                    openAction = provider.openAction,
                )
            }

        val allProviders = builtInProviders + dynamicCards
        val readyPackages = buildSet {
            addAll(installedPackageNames)
            allProviders.filter { it.isReady }.forEach { add(it.packageName) }
        }

        val suggestions = catalog?.modules.orEmpty()
            .filter(::isDatabaseMarketplaceListing)
            .mapNotNull { listing ->
                val compatibility = MarketplaceCompatibilityPolicy.evaluate(
                    listing = listing,
                    sdk = sdk,
                    supportedAbis = supportedAbis,
                )
                if (!compatibility.compatible) return@mapNotNull null
                val pkg = listing.packageName ?: listing.id
                DatabaseMarketplaceSuggestion(
                    listing = listing,
                    model = inferModelKind(listing),
                    compatibilitySummary = compatibility.reason,
                    isInstalled = pkg in readyPackages || listing.id in readyPackages,
                )
            }
            .filterNot { it.isInstalled }
            .sortedBy { it.listing.name.lowercase() }

        return DatabaseHubSnapshot(
            readyProviders = allProviders.filter { it.isReady },
            diagnosticProviders = allProviders.filter { it.isDiagnostic },
            missingProviders = allProviders.filter {
                it.packState == RuntimePackState.Missing || it.packState == RuntimePackState.Checking
            },
            marketplaceSuggestions = suggestions,
            modelGuides = modelGuides,
            driverSeparationNote = DRIVER_SEPARATION_NOTE,
        )
    }
}
