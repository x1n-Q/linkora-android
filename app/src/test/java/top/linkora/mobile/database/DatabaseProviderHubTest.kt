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

