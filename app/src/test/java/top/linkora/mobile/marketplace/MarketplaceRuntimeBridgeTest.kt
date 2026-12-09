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

