package top.linkora.mobile.database

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import top.linkora.mobile.mariadb.MariaDbRuntimePhase
import top.linkora.mobile.mariadb.MariaDbRuntimeState
import top.linkora.mobile.marketplace.MarketplaceCatalog
import top.linkora.mobile.marketplace.MarketplaceDistribution
import top.linkora.mobile.marketplace.MarketplaceListing
import top.linkora.mobile.marketplace.MarketplaceModuleType
import top.linkora.mobile.marketplace.MarketplaceSource
import top.linkora.mobile.marketplace.MarketplaceTrust
import top.linkora.mobile.runtime.RuntimePackInspection
import top.linkora.mobile.runtime.RuntimePackState
import top.linkora.mobile.runtime.RuntimePacks

class DatabaseProviderHubTest {
    private val validHash = "a".repeat(64)

    private fun listing(
        id: String,
        name: String,
        capabilities: Set<String>,
        architectures: Set<String> = setOf("arm64-v8a"),
        minSdk: Int = 26,
        published: Boolean = true,
        hasDistribution: Boolean = true,
    ) = MarketplaceListing(
        id = id,
        name = name,
        type = MarketplaceModuleType.Runtime,
        packageName = id,
        openAction = null,
        iconUrl = null,
        publisher = "Linkora",
        trust = MarketplaceTrust.Official,
        version = "1.0.0",
        versionCode = 1L,
        contractVersion = 1,
        minSdk = minSdk,
        architectures = architectures,
        capabilities = capabilities,
        dependencies = emptySet(),
        summary = "Summary for $name",
        description = "Description for $name",
        featured = false,
        published = published,
        distribution = if (hasDistribution) {
            MarketplaceDistribution(
                format = "apk",
                url = "https://example.com/$id.apk",
                sha256 = validHash,
                signerSha256 = validHash,
                sizeBytes = 1024L,
            )
        } else {
            null
        },
        source = MarketplaceSource("https://github.com/linkora/runtime", "MIT"),
        contributors = emptyList(),
    )

    @Test
    fun emptyStateWhenNoProvidersInstalledShowsModelGuidesAndCompatibleSuggestionsOnly() {
        val catalog = MarketplaceCatalog(
            schemaVersion = 1,
            generatedAt = "2026-12-08T00:00:00Z",
            modules = listOf(
                listing(
                    id = "top.linkora.runtime.mariadb",
                    name = "MariaDB",
                    capabilities = setOf("database.mysql"),
                ),
                listing(
                    id = "top.linkora.runtime.php",
                    name = "PHP",
                    capabilities = setOf("runtime.php"),
                ),
                listing(
                    id = "top.linkora.runtime.x86only.db",
                    name = "Unsupported DB",
                    capabilities = setOf("database.postgresql"),
                    architectures = setOf("x86_64"),
                ),
                listing(
                    id = "top.linkora.runtime.future.db",
                    name = "Unpublished DB",
                    capabilities = setOf("database.sqlite"),
                    published = false,
                    hasDistribution = false,
                ),
                listing(
                    id = "community.qa.postgresql",
                    name = "PostgreSQL Runtime (QA)",
                    capabilities = setOf("database.postgresql"),
                ).copy(trust = MarketplaceTrust.Community),
            ),
        )

        val snapshot = DatabaseProviderHub.build(
            sqliteInspection = RuntimePackInspection(
                spec = RuntimePacks.Sqlite,
                state = RuntimePackState.Missing,
                message = "SQLite not installed",
            ),
            mariaDbInspection = RuntimePackInspection(
                spec = RuntimePacks.MariaDb,
                state = RuntimePackState.Missing,
                message = "MariaDB not installed",
            ),
            mariaDbRuntimeState = MariaDbRuntimeState(),
            catalog = catalog,
            sdk = 31,
            supportedAbis = setOf("arm64-v8a"),
        )

        assertTrue(snapshot.isEmptyState)
        assertTrue(snapshot.readyProviders.isEmpty())
        assertTrue(snapshot.diagnosticProviders.isEmpty())
        assertEquals(listOf("top.linkora.runtime.mariadb"), snapshot.marketplaceSuggestions.map { it.listing.id })

        // Model guides respect distinct database models and never claim PostgreSQL/Valkey are ready now
        assertEquals(listOf("SQLite", "MariaDB", "PostgreSQL", "Valkey"), snapshot.modelGuides.map { it.title })
        assertTrue(snapshot.modelGuides.first { it.title == "SQLite" }.availableNow)
        assertTrue(snapshot.modelGuides.first { it.title == "MariaDB" }.availableNow)
        assertFalse(snapshot.modelGuides.first { it.title == "PostgreSQL" }.availableNow)
        assertFalse(snapshot.modelGuides.first { it.title == "Valkey" }.availableNow)
        assertTrue(snapshot.driverSeparationNote.contains("PHP and Node.js"))
    }

    @Test
    fun invalidOrIncompatibleProvidersAppearOnlyInDiagnosticsNotReadyControls() {
        val snapshot = DatabaseProviderHub.build(
            sqliteInspection = RuntimePackInspection(
                spec = RuntimePacks.Sqlite,
                state = RuntimePackState.Invalid,
                message = "Signature mismatch",
            ),
            mariaDbInspection = RuntimePackInspection(
                spec = RuntimePacks.MariaDb,
                state = RuntimePackState.Incompatible,
                message = "Unsupported ABI",
            ),
            mariaDbRuntimeState = MariaDbRuntimeState(),
            catalog = null,
            sdk = 31,
            supportedAbis = setOf("arm64-v8a"),
        )

        assertTrue(snapshot.isEmptyState)
        assertTrue(snapshot.readyProviders.isEmpty())
        assertEquals(listOf("sqlite", "mariadb"), snapshot.diagnosticProviders.map { it.id })
        assertTrue(snapshot.diagnosticProviders.all { it.isDiagnostic && !it.isReady })
    }

    @Test
    fun readyProvidersExposeModelAccurateStatusAndExcludeAlreadyInstalledSuggestions() {
        val catalog = MarketplaceCatalog(
            schemaVersion = 1,
            generatedAt = "2026-12-08T00:00:00Z",
            modules = listOf(
                listing(
                    id = "top.linkora.runtime.mariadb",
                    name = "MariaDB",
                    capabilities = setOf("database.mysql"),
                ),
            ),
        )

        val stoppedSnapshot = DatabaseProviderHub.build(
            sqliteInspection = RuntimePackInspection(
                spec = RuntimePacks.Sqlite,
                state = RuntimePackState.Ready,
                message = "SQLite ready",
            ),
            mariaDbInspection = RuntimePackInspection(
                spec = RuntimePacks.MariaDb,
                state = RuntimePackState.Ready,
                message = "MariaDB ready",
            ),
            mariaDbRuntimeState = MariaDbRuntimeState(phase = MariaDbRuntimePhase.Idle),
            catalog = catalog,
            sdk = 31,
            supportedAbis = setOf("arm64-v8a"),
        )

        assertFalse(stoppedSnapshot.isEmptyState)
        assertEquals(listOf("sqlite", "mariadb"), stoppedSnapshot.readyProviders.map { it.id })
        assertTrue(stoppedSnapshot.marketplaceSuggestions.isEmpty())

        val sqliteCard = stoppedSnapshot.readyProviders.first { it.id == DatabaseProviderHub.PROVIDER_SQLITE }
        assertEquals(DatabaseModelKind.ProjectFile, sqliteCard.model)
        assertFalse(sqliteCard.isServerRunning)

        val mariaCard = stoppedSnapshot.readyProviders.first { it.id == DatabaseProviderHub.PROVIDER_MARIADB }
        assertEquals(DatabaseModelKind.RelationalServer, mariaCard.model)
        assertFalse(mariaCard.isServerRunning)
        assertTrue(mariaCard.statusSummary.contains("Stopped"))
    }

    @Test
    fun dynamicV2DatabaseRuntimeIsHiddenWhenMissingAndReadyWhenInstalled() {
        val missingInspectionSqlite = RuntimePackInspection(
            spec = RuntimePacks.Sqlite,
            state = RuntimePackState.Missing,
            message = "SQLite not installed",
        )
        val missingInspectionMaria = RuntimePackInspection(
            spec = RuntimePacks.MariaDb,
            state = RuntimePackState.Missing,
            message = "MariaDB not installed",
        )

        val notInstalledSnapshot = DatabaseProviderHub.build(
            sqliteInspection = missingInspectionSqlite,
            mariaDbInspection = missingInspectionMaria,
            mariaDbRuntimeState = MariaDbRuntimeState(),
            catalog = null,
            discoveredProviders = emptyList(),
            sdk = 31,
            supportedAbis = setOf("arm64-v8a"),
        )
        assertTrue(notInstalledSnapshot.isEmptyState)
        assertTrue(notInstalledSnapshot.readyProviders.isEmpty())
        assertFalse(notInstalledSnapshot.missingProviders.any { it.id == "top.linkora.runtime.postgresql" })

        val installedSnapshot = DatabaseProviderHub.build(
            sqliteInspection = missingInspectionSqlite,
            mariaDbInspection = missingInspectionMaria,
            mariaDbRuntimeState = MariaDbRuntimeState(),
            catalog = null,
            discoveredProviders = listOf(
                top.linkora.mobile.marketplace.DiscoveredMarketplaceProvider(
                    id = "top.linkora.runtime.postgresql",
                    name = "PostgreSQL Runtime",
                    packageName = "top.linkora.runtime.postgresql",
                    version = "18.7",
                    type = MarketplaceModuleType.Runtime,
                    openAction = "top.linkora.runtime.postgresql.OPEN",
                    summary = "Runs PostgreSQL 18 on loopback with private persistent storage.",
                    capabilities = listOf("database.postgresql", "runtime.status", "runtime.control"),
                ),
            ),
            sdk = 31,
            supportedAbis = setOf("arm64-v8a"),
        )
        assertFalse(installedSnapshot.isEmptyState)
        assertEquals(listOf("top.linkora.runtime.postgresql"), installedSnapshot.readyProviders.map { it.id })
        val pgCard = installedSnapshot.readyProviders.single()
        assertEquals("PostgreSQL", pgCard.displayName)
        assertEquals(DatabaseModelKind.RelationalServer, pgCard.model)
        assertEquals("top.linkora.runtime.postgresql.OPEN", pgCard.openAction)
        assertTrue(pgCard.isReady)
    }
}
