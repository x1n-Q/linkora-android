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

