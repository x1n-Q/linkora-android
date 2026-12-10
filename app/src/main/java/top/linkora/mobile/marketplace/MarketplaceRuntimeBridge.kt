package top.linkora.mobile.marketplace

import top.linkora.mobile.runtime.RuntimePackArtifact
import top.linkora.mobile.runtime.RuntimePackCatalog
import top.linkora.mobile.runtime.RuntimePackInspection
import top.linkora.mobile.runtime.RuntimePackState
import top.linkora.mobile.runtime.RuntimePackUiState
import top.linkora.mobile.ui.marketplace.MarketplaceInstalledItem

/**
 * Bridges official code-free runtime packs (executed by Core) with Marketplace
 * listings and installed-module views, while preserving independent Binder
 * module installability via catalog packageName + distribution metadata.
 */
object MarketplaceRuntimeBridge {
    fun coreRuntimePackInspections(
        runtimePackState: RuntimePackUiState,
    ): List<RuntimePackInspection> = listOf(
        runtimePackState.node,
        runtimePackState.php,
        runtimePackState.mariaDb,
        runtimePackState.sqlite,
        runtimePackState.valkey,
        runtimePackState.nginx,
        runtimePackState.connector,
    )

    fun installedRuntimePackItems(
        runtimePackState: RuntimePackUiState,
    ): List<MarketplaceInstalledItem> = coreRuntimePackInspections(runtimePackState)
        .filter { it.state == RuntimePackState.Ready }
        .map { inspection ->
            MarketplaceInstalledItem(
                id = inspection.spec.packageName,
                name = inspection.spec.displayName
                    .removeSuffix(" Runtime Pack")
                    .removeSuffix(" Pack"),
                packageName = inspection.spec.packageName,
                version = inspection.spec.runtimeVersion,
                type = MarketplaceModuleType.Runtime,
                status = "Ready",
            )
        }

    fun resolveRuntimeId(
        listing: MarketplaceListing,
        runtimePackState: RuntimePackUiState,
        artifactResolver: (String) -> RuntimePackArtifact? = RuntimePackCatalog::resolve,
    ): String? {
        if (listing.type != MarketplaceModuleType.Runtime || !listing.published) return null
        val inspection = coreRuntimePackInspections(runtimePackState)
            .firstOrNull { it.spec.packageName == listing.id } ?: return null
        val artifact = artifactResolver(inspection.spec.id) ?: return null
        if (artifact.downloadUrl.isBlank()) return null
        val distribution = listing.distribution ?: return null
        return inspection.spec.id.takeIf {
            listing.version == inspection.spec.runtimeVersion &&
                listing.contractVersion == inspection.spec.protocolVersion &&
                artifact.abi in listing.architectures &&
                distribution.url == artifact.downloadUrl &&
                distribution.sha256 == artifact.archiveSha256 &&
                distribution.signerSha256 in inspection.spec.trustedSignerSha256
        }
    }

    fun installableIds(
        marketplaceState: MarketplaceUiState,
        runtimePackState: RuntimePackUiState,
        artifactResolver: (String) -> RuntimePackArtifact? = RuntimePackCatalog::resolve,
    ): Set<String> = (marketplaceState as? MarketplaceUiState.Ready)
        ?.catalog
        ?.modules
        .orEmpty()
        .mapNotNull { listing ->
            listing.id.takeIf {
                resolveRuntimeId(listing, runtimePackState, artifactResolver) != null ||
                    (listing.published && listing.packageName != null && listing.distribution != null)
            }
        }
        .toSet()
}
