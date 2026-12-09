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

