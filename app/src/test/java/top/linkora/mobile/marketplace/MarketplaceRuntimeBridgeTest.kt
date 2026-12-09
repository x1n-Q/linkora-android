package top.linkora.mobile.marketplace

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import top.linkora.mobile.runtime.RuntimePackArtifact
import top.linkora.mobile.runtime.RuntimePackCatalog
import top.linkora.mobile.runtime.RuntimePackInspection
import top.linkora.mobile.runtime.RuntimePackState
import top.linkora.mobile.runtime.RuntimePackUiState
import top.linkora.mobile.runtime.RuntimePacks

class MarketplaceRuntimeBridgeTest {
    private val releaseSigner = RuntimePacks.Node.trustedSignerSha256.single()
    private val sampleArchiveHash = "b".repeat(64)
    private val sqliteReleaseUrl =
        "https://github.com/x1n-Q/linkora-runtime-packs/releases/download/runtime-packs-v0.8.0/linkora-runtime-sqlite-arm64-v8a.apk"

    private fun packState(
        sqliteState: RuntimePackState = RuntimePackState.Missing,
    ) = RuntimePackUiState(
        node = RuntimePackInspection(RuntimePacks.Node, RuntimePackState.Missing, "Node missing"),
        php = RuntimePackInspection(RuntimePacks.Php, RuntimePackState.Missing, "PHP missing"),
        mariaDb = RuntimePackInspection(RuntimePacks.MariaDb, RuntimePackState.Missing, "MariaDB missing"),
        sqlite = RuntimePackInspection(RuntimePacks.Sqlite, sqliteState, "SQLite $sqliteState"),
        connector = RuntimePackInspection(RuntimePacks.Connector, RuntimePackState.Missing, "Connector missing"),
    )

    private fun sqliteListing(
        published: Boolean = true,
        url: String = sqliteReleaseUrl,
        sha256: String = sampleArchiveHash,
        signerSha256: String = releaseSigner,
        version: String = RuntimePacks.Sqlite.runtimeVersion,
        contractVersion: Int = RuntimePacks.Sqlite.protocolVersion,
    ) = MarketplaceListing(
        id = "top.linkora.runtime.sqlite",
        name = "SQLite",
        type = MarketplaceModuleType.Runtime,
        packageName = null,
        openAction = null,
        iconUrl = null,
        publisher = "Linkora",
        trust = MarketplaceTrust.Official,
        version = version,
        versionCode = 1L,
        contractVersion = contractVersion,
        minSdk = 26,
        architectures = setOf("arm64-v8a"),
        capabilities = setOf("database.sqlite"),
        dependencies = emptySet(),
        summary = "Project-local SQLite CLI runtime",
        description = "Run SQLite queries and imports inside project storage.",
        featured = false,
        published = published,
        distribution = if (published) {
            MarketplaceDistribution(
                format = "apk",
                url = url,
                sha256 = sha256,
                signerSha256 = signerSha256,
                sizeBytes = 1_989_651L,
            )
        } else {
            null
        },
        source = MarketplaceSource("https://github.com/x1n-Q/linkora-runtime-packs", "Public Domain"),
        contributors = emptyList(),
    )

    private fun sqliteArtifact(
        downloadUrl: String = sqliteReleaseUrl,
        archiveSha256: String = sampleArchiveHash,
    ) = RuntimePackArtifact(
        spec = RuntimePacks.Sqlite,
        abi = "arm64-v8a",
        fileName = "linkora-runtime-sqlite-arm64-v8a.apk",
        downloadUrl = downloadUrl,
        estimatedBytes = 1_989_651L,
        archiveSha256 = archiveSha256,
    )

    @Test
    fun resolvesSqliteRuntimeIdWhenPublishedListingMatchesTrustedArtifact() {
        val resolved = MarketplaceRuntimeBridge.resolveRuntimeId(
            listing = sqliteListing(),
            runtimePackState = packState(),
            artifactResolver = { id -> if (id == "sqlite") sqliteArtifact() else null },
        )
        assertEquals("sqlite", resolved)
    }

    @Test
    fun rejectsSqliteWhenArtifactHasBlankDownloadUrlOrMismatchedTrust() {
        val state = packState()
        assertNull(
            MarketplaceRuntimeBridge.resolveRuntimeId(
                listing = sqliteListing(),
                runtimePackState = state,
                artifactResolver = { id ->
                    if (id == "sqlite") sqliteArtifact(downloadUrl = "") else null
                },
            ),
        )
        assertNull(
            MarketplaceRuntimeBridge.resolveRuntimeId(
                listing = sqliteListing(published = false),
                runtimePackState = state,
                artifactResolver = { id -> if (id == "sqlite") sqliteArtifact() else null },
            ),
        )
        assertNull(
            MarketplaceRuntimeBridge.resolveRuntimeId(
                listing = sqliteListing(sha256 = "c".repeat(64)),
                runtimePackState = state,
                artifactResolver = { id -> if (id == "sqlite") sqliteArtifact() else null },
            ),
        )
        assertNull(
            MarketplaceRuntimeBridge.resolveRuntimeId(
                listing = sqliteListing(signerSha256 = "d".repeat(64)),
                runtimePackState = state,
                artifactResolver = { id -> if (id == "sqlite") sqliteArtifact() else null },
            ),
        )
        assertNull(
            MarketplaceRuntimeBridge.resolveRuntimeId(
                listing = sqliteListing(contractVersion = 2),
                runtimePackState = state,
                artifactResolver = { id -> if (id == "sqlite") sqliteArtifact() else null },
            ),
        )
    }

    @Test
    fun installableIdsCoverBothVerifiedSqlitePackAndPublishedV2BinderModules() {
        val binderListing = MarketplaceListing(
            id = "top.linkora.runtime.example",
            name = "Example Binder Runtime",
            type = MarketplaceModuleType.Runtime,
            packageName = "top.linkora.runtime.example",
            openAction = "top.linkora.runtime.example.OPEN",
            iconUrl = null,
            publisher = "Linkora",
            trust = MarketplaceTrust.Official,
            version = "1.0.0",
            versionCode = 1L,
            contractVersion = 2,
            minSdk = 26,
            architectures = setOf("arm64-v8a"),
            capabilities = setOf("runtime.status"),
            dependencies = emptySet(),
            summary = "Independent Binder runtime",
            description = "Installed independently over the v2 Binder contract.",
            featured = false,
            published = true,
            distribution = MarketplaceDistribution(
                format = "apk",
                url = "https://github.com/x1n-Q/linkora-runtime-packs/releases/download/v1/example.apk",
                sha256 = "e".repeat(64),
                signerSha256 = releaseSigner,
                sizeBytes = 4_096L,
            ),
            source = MarketplaceSource("https://github.com/x1n-Q/linkora-runtime-packs", "MIT"),
            contributors = emptyList(),
        )
        val readyState = MarketplaceUiState.Ready(
            catalog = MarketplaceCatalog(
                schemaVersion = 1,
                generatedAt = "2026-12-08T00:00:00Z",
                modules = listOf(sqliteListing(), binderListing),
            ),
            discoveredProviders = emptyList(),
        )
        val ids = MarketplaceRuntimeBridge.installableIds(
            marketplaceState = readyState,
            runtimePackState = packState(),
            artifactResolver = { id -> if (id == "sqlite") sqliteArtifact() else null },
        )
        assertEquals(setOf("top.linkora.runtime.sqlite", "top.linkora.runtime.example"), ids)
    }

    @Test
    fun installedRuntimePackItemsIncludeSqliteOnlyWhenReady() {
        assertTrue(MarketplaceRuntimeBridge.installedRuntimePackItems(packState(RuntimePackState.Missing)).isEmpty())
        assertTrue(MarketplaceRuntimeBridge.installedRuntimePackItems(packState(RuntimePackState.Invalid)).isEmpty())
        val items = MarketplaceRuntimeBridge.installedRuntimePackItems(packState(RuntimePackState.Ready))
        assertEquals(1, items.size)
        assertEquals("top.linkora.runtime.sqlite", items.single().packageName)
        assertEquals("SQLite", items.single().name)
        assertEquals("Ready", items.single().status)
    }

    @Test
    fun bundledSqliteAndPythonListingsRemainInstallableThroughTheirOwnArchitectures() {
        val catalog = MarketplaceCatalogParser.parse(
            File("src/main/assets/marketplace/catalog-v1.json").readText(),
        )
        val sqlite = catalog.modules.single { it.id == "top.linkora.runtime.sqlite" }
        val python = catalog.modules.single { it.id == "top.linkora.runtime.python" }
        val state = MarketplaceUiState.Ready(catalog, discoveredProviders = emptyList())
        val sqliteResolver: (String) -> RuntimePackArtifact? = { id ->
            RuntimePackCatalog.release(id)?.let {
                RuntimePackCatalog.resolve(it, setOf("arm64-v8a"))
            }
        }

        assertEquals(
            "sqlite",
            MarketplaceRuntimeBridge.resolveRuntimeId(sqlite, packState(), sqliteResolver),
        )
        assertNull(MarketplaceRuntimeBridge.resolveRuntimeId(python, packState(), sqliteResolver))
        val installable = MarketplaceRuntimeBridge.installableIds(state, packState(), sqliteResolver)
        assertTrue(installable.containsAll(setOf(sqlite.id, python.id)))
    }
}
