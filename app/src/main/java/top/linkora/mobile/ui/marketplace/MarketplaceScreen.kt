package top.linkora.mobile.ui.marketplace

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import top.linkora.mobile.R
import top.linkora.mobile.marketplace.MarketplaceCompatibilityPolicy
import top.linkora.mobile.marketplace.MarketplaceContributor
import top.linkora.mobile.marketplace.MarketplaceListing
import top.linkora.mobile.marketplace.MarketplaceModuleType
import top.linkora.mobile.marketplace.MarketplaceTrust
import top.linkora.mobile.marketplace.MarketplaceUiState

data class MarketplaceInstalledItem(
    val id: String,
    val name: String,
    val packageName: String,
    val version: String,
    val type: MarketplaceModuleType,
    val status: String,
    val iconUrl: String? = null,
    val openAction: String? = null,
    val summary: String = "",
)

private enum class MarketplaceSection(val label: String) {
    Discover("All"),
    Runtimes("Runtimes"),
    Extensions("Extensions"),
    Installed("Installed"),
}

private data class MarketplacePalette(
    val background: Color,
    val surface: Color,
    val elevated: Color,
    val text: Color,
    val muted: Color,
    val border: Color,
    val accent: Color,
    val accentSoft: Color,
    val success: Color,
    val warning: Color,
)

private fun MarketplaceListing.isInstalledIn(installed: List<MarketplaceInstalledItem>): Boolean =
    installed.any { item ->
        item.id == id ||
            item.packageName == id ||
            (packageName != null && item.packageName == packageName)
    }

@Composable
fun MarketplaceScreen(
    state: MarketplaceUiState,
    installed: List<MarketplaceInstalledItem>,
    installableIds: Set<String>,
    installingIds: Set<String> = emptySet(),
    onRefresh: () -> Unit,
    onInstall: (MarketplaceListing) -> Unit,
    onOpen: (MarketplaceListing, MarketplaceInstalledItem) -> Unit,
    onOpenInstalled: (MarketplaceInstalledItem) -> Unit = {},
) {
    val colors = marketplacePalette(MaterialTheme.colorScheme)
    MarketplaceSystemBars(colors.background.luminance() < 0.5f)
    var sectionName by rememberSaveable { mutableStateOf(MarketplaceSection.Discover.name) }
    var query by rememberSaveable { mutableStateOf("") }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    val section = MarketplaceSection.valueOf(sectionName)
    val catalog = (state as? MarketplaceUiState.Ready)?.catalog
    val selected = catalog?.modules?.firstOrNull { it.id == selectedId }
    val selectedInstalled = selected?.let { listing ->
        installed.firstOrNull {
            it.id == listing.id ||
                it.packageName == listing.id ||
                (listing.packageName != null && it.packageName == listing.packageName)
        }
    }
    BackHandler(enabled = selected != null) { selectedId = null }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = colors.background,
        contentColor = colors.text,
    ) {
        when {
            selected != null -> MarketplaceDetails(
                listing = selected,
                installed = selected.isInstalledIn(installed),
                installable = selected.id in installableIds,
                installing = selected.id in installingIds,
                installedOpenAction = selectedInstalled?.openAction,
                colors = colors,
                onBack = { selectedId = null },
                onInstall = { onInstall(selected) },
                onOpen = { selectedInstalled?.let { onOpen(selected, it) } },
            )
            else -> MarketplaceCatalog(
                state = state,
                section = section,
                query = query,
                installed = installed,
                colors = colors,
                onQueryChange = { query = it },
                onSectionChange = { sectionName = it.name },
                onSelect = { selectedId = it.id },
                onOpenInstalled = onOpenInstalled,
                onRefresh = onRefresh,
            )
        }
    }
}

@Composable
private fun MarketplaceCatalog(
    state: MarketplaceUiState,
    section: MarketplaceSection,
    query: String,
    installed: List<MarketplaceInstalledItem>,
    colors: MarketplacePalette,
    onQueryChange: (String) -> Unit,
    onSectionChange: (MarketplaceSection) -> Unit,
    onSelect: (MarketplaceListing) -> Unit,
    onOpenInstalled: (MarketplaceInstalledItem) -> Unit,
    onRefresh: () -> Unit,
) {
    val catalog = (state as? MarketplaceUiState.Ready)?.catalog
    val remoteWarning = (state as? MarketplaceUiState.Ready)?.remoteCatalogWarning
    val normalizedQuery = query.trim().lowercase()
    val visible = catalog?.modules.orEmpty().filter { listing ->
        val typeMatches = when (section) {
            MarketplaceSection.Discover -> true
            MarketplaceSection.Runtimes -> listing.type == MarketplaceModuleType.Runtime
            MarketplaceSection.Extensions -> listing.type == MarketplaceModuleType.Extension
            MarketplaceSection.Installed -> listing.isInstalledIn(installed)
        }
        val queryMatches = normalizedQuery.isEmpty() || listOf(
            listing.name,
            listing.publisher,
            listing.summary,
            listing.capabilities.joinToString(" "),
        ).any { normalizedQuery in it.lowercase() }
        typeMatches && queryMatches
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(
                    painter = painterResource(R.drawable.ic_linkora_mark),
                    contentDescription = "Linkora",
                    modifier = Modifier.size(width = 20.dp, height = 26.dp),
                )
                Text(
                    "Modules",
                    modifier = Modifier.padding(start = 9.dp).weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                IconButton(onClick = onRefresh, modifier = Modifier.size(36.dp)) {
                    Icon(
                        Icons.Rounded.Refresh,
                        contentDescription = "Refresh modules",
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
        item {
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text("Search runtimes & extensions", fontSize = 13.sp) },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                shape = RoundedCornerShape(10.dp),
            )
        }
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = colors.elevated,
                shape = RoundedCornerShape(9.dp),
                border = BorderStroke(1.dp, colors.border),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    MarketplaceSection.entries.forEach { candidate ->
                        MarketplaceTab(
                            label = candidate.label,
                            selected = candidate == section,
                            colors = colors,
                            modifier = Modifier.weight(1f),
                            onClick = { onSectionChange(candidate) },
                        )
                    }
                }
            }
        }
        if (!remoteWarning.isNullOrBlank()) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth().clickable(onClick = onRefresh),
                    color = colors.elevated,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, colors.warning),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Rounded.Warning,
                            contentDescription = null,
                            tint = colors.warning,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            remoteWarning,
                            modifier = Modifier.padding(start = 8.dp).weight(1f),
                            color = colors.text,
                            fontSize = 11.5.sp,
                        )
                    }
                }
            }
        }
        when (state) {
            MarketplaceUiState.Loading -> item {
                MarketplaceEmpty("Loading modules...", colors)
            }
            is MarketplaceUiState.Failed -> item {
                MarketplaceEmpty(state.message, colors)
            }
            is MarketplaceUiState.Ready -> {
                val external = installed.filter { installedItem ->
                    val notInCatalog = state.catalog.modules.none {
                        it.id == installedItem.id ||
                            it.id == installedItem.packageName ||
                            (it.packageName != null && it.packageName == installedItem.packageName)
                    }
                    val typeMatches = when (section) {
                        MarketplaceSection.Discover, MarketplaceSection.Installed -> true
                        MarketplaceSection.Runtimes -> installedItem.type == MarketplaceModuleType.Runtime
                        MarketplaceSection.Extensions -> installedItem.type == MarketplaceModuleType.Extension
                    }
                    val queryMatches = normalizedQuery.isEmpty() || listOf(
                        installedItem.name,
                        installedItem.packageName,
                        installedItem.summary,
                    ).any { normalizedQuery in it.lowercase() }
                    notInCatalog && typeMatches && queryMatches
                }
                if (section == MarketplaceSection.Installed) {
                    if (visible.isEmpty() && external.isEmpty()) {
                        item { MarketplaceEmpty("No installed modules", colors) }
                    } else {
                        item {
                            DetailGroup(colors) {
                                visible.forEachIndexed { index, listing ->
                                    MarketplaceListingRow(
                                        listing = listing,
                                        installed = true,
                                        colors = colors,
                                        onClick = { onSelect(listing) },
                                        last = index == visible.lastIndex && external.isEmpty(),
                                    )
                                }
                                external.forEachIndexed { index, provider ->
                                    InstalledProviderRow(
                                        item = provider,
                                        colors = colors,
                                        onClick = if (provider.openAction != null) {
                                            { onOpenInstalled(provider) }
                                        } else {
                                            null
                                        },
                                        last = index == external.lastIndex,
                                    )
                                }
                            }
                        }
                    }
                } else {
                    if (visible.isEmpty() && external.isEmpty()) {
                        item { MarketplaceEmpty("No matching modules", colors) }
                    } else if (section == MarketplaceSection.Discover && query.isBlank()) {
                        val runtimes = visible.filter { it.type == MarketplaceModuleType.Runtime }
                        val externalRuntimes = external.filter { it.type == MarketplaceModuleType.Runtime }
                        val extensions = visible.filter { it.type == MarketplaceModuleType.Extension }
                        val externalExtensions = external.filter { it.type == MarketplaceModuleType.Extension }
                        if (runtimes.isNotEmpty() || externalRuntimes.isNotEmpty()) {
                            item { MarketplaceSectionLabel("RUNTIMES", colors) }
                            item {
                                DetailGroup(colors) {
                                    runtimes.forEachIndexed { index, listing ->
                                        MarketplaceListingRow(
                                            listing = listing,
                                            installed = listing.isInstalledIn(installed),
                                            colors = colors,
                                            onClick = { onSelect(listing) },
                                            last = index == runtimes.lastIndex && externalRuntimes.isEmpty(),
                                        )
                                    }
                                    externalRuntimes.forEachIndexed { index, provider ->
                                        InstalledProviderRow(
                                            item = provider,
                                            colors = colors,
                                            onClick = if (provider.openAction != null) {
                                                { onOpenInstalled(provider) }
                                            } else {
                                                null
                                            },
                                            last = index == externalRuntimes.lastIndex,
                                        )
                                    }
                                }
                            }
                        }
                        if (extensions.isNotEmpty() || externalExtensions.isNotEmpty()) {
                            item { MarketplaceSectionLabel("EXTENSIONS", colors) }
                            item {
                                DetailGroup(colors) {
                                    extensions.forEachIndexed { index, listing ->
                                        MarketplaceListingRow(
                                            listing = listing,
                                            installed = listing.isInstalledIn(installed),
                                            colors = colors,
                                            onClick = { onSelect(listing) },
                                            last = index == extensions.lastIndex && externalExtensions.isEmpty(),
                                        )
                                    }
                                    externalExtensions.forEachIndexed { index, provider ->
                                        InstalledProviderRow(
                                            item = provider,
                                            colors = colors,
                                            onClick = if (provider.openAction != null) {
                                                { onOpenInstalled(provider) }
                                            } else {
                                                null
                                            },
                                            last = index == externalExtensions.lastIndex,
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        item {
                            DetailGroup(colors) {
                                visible.forEachIndexed { index, listing ->
                                    MarketplaceListingRow(
                                        listing = listing,
                                        installed = listing.isInstalledIn(installed),
                                        colors = colors,
                                        onClick = { onSelect(listing) },
                                        last = index == visible.lastIndex && external.isEmpty(),
                                    )
                                }
                                external.forEachIndexed { index, provider ->
                                    InstalledProviderRow(
                                        item = provider,
                                        colors = colors,
                                        onClick = if (provider.openAction != null) {
                                            { onOpenInstalled(provider) }
                                        } else {
                                            null
                                        },
                                        last = index == external.lastIndex,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MarketplaceTab(
    label: String,
    selected: Boolean,
    colors: MarketplacePalette,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        modifier = modifier.clickable(onClick = onClick),
        color = if (selected) colors.surface else Color.Transparent,
        contentColor = if (selected) colors.text else colors.muted,
        shape = RoundedCornerShape(6.dp),
        border = if (selected) BorderStroke(1.dp, colors.border) else null,
    ) {
        Box(
            modifier = Modifier.padding(vertical = 7.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                label,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun MarketplaceSectionLabel(label: String, colors: MarketplacePalette) {
    Text(
        label,
        color = colors.muted,
        fontWeight = FontWeight.Bold,
        fontSize = 11.sp,
        letterSpacing = 0.8.sp,
        modifier = Modifier.padding(top = 4.dp, start = 2.dp),
    )
}

@Composable
private fun MarketplaceListingRow(
    listing: MarketplaceListing,
    installed: Boolean,
    colors: MarketplacePalette,
    onClick: () -> Unit,
    last: Boolean = false,
) {
    val trustTag = when (listing.trust) {
        MarketplaceTrust.Official -> "Official"
        MarketplaceTrust.Reviewed -> "Reviewed"
        MarketplaceTrust.Community -> "Community"
        MarketplaceTrust.Unverified -> "Unverified"
    }
    Column(modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ModuleIcon(listing, colors)
            Column(modifier = Modifier.weight(1f).padding(horizontal = 11.dp)) {
                Text(
                    listing.name,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${listing.version} · $trustTag · v${listing.contractVersion}",
                    modifier = Modifier.padding(top = 2.dp),
                    color = colors.muted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val rightText = when {
                installed && listing.openAction != null -> "Open"
                installed -> "Ready"
                !listing.published -> "Preview"
                else -> "Install"
            }
            Text(
                rightText,
                color = when {
                    installed && listing.openAction != null -> colors.accent
                    installed -> colors.success
                    !listing.published -> colors.warning
                    else -> colors.accent
                },
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        if (!last) HorizontalDivider(color = colors.border)
    }
}

@Composable
private fun InstalledProviderRow(
    item: MarketplaceInstalledItem,
    colors: MarketplacePalette,
    onClick: (() -> Unit)? = null,
    last: Boolean = false,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MarketplaceModuleIcon(
                iconUrl = item.iconUrl,
                fallback = if (item.type == MarketplaceModuleType.Runtime) Icons.Rounded.Memory else Icons.Rounded.Extension,
                modifier = Modifier.size(36.dp),
                containerColor = colors.elevated,
                tint = colors.accent,
                contentDescription = item.name,
            )
            Column(modifier = Modifier.weight(1f).padding(horizontal = 11.dp)) {
                Text(
                    item.name,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${item.packageName} · ${item.version.ifBlank { "local" }}",
                    color = colors.muted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                if (onClick != null) "Open" else item.status,
                color = if (onClick != null) colors.accent else colors.success,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        if (!last) HorizontalDivider(color = colors.border)
    }
}

@Composable
private fun ModuleIcon(listing: MarketplaceListing, colors: MarketplacePalette) {
    val icon = when {
        listing.capabilities.any { it.startsWith("database.") } ||
            listing.name.contains("database", true) ||
            listing.name.contains("maria", true) ||
            listing.name.contains("sqlite", true) -> Icons.Rounded.Inventory2
        listing.type == MarketplaceModuleType.Runtime -> Icons.Rounded.Code
        else -> Icons.Rounded.Extension
    }
    MarketplaceModuleIcon(
        iconUrl = listing.iconUrl,
        fallback = icon,
        modifier = Modifier.size(36.dp),
        containerColor = colors.elevated,
        tint = colors.accent,
        contentDescription = listing.name,
    )
}

@Composable
private fun MarketplaceDetails(
    listing: MarketplaceListing,
    installed: Boolean,
    installable: Boolean,
    installing: Boolean,
    installedOpenAction: String?,
    colors: MarketplacePalette,
    onBack: () -> Unit,
    onInstall: () -> Unit,
    onOpen: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    val compatibility = remember(listing) { MarketplaceCompatibilityPolicy.evaluate(listing) }
    val openAction = listing.openAction ?: installedOpenAction
    val actionEnabled = if (installed) {
        openAction != null
    } else {
        listing.published && compatibility.compatible && installable && !installing
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                }
                Text(
                    listing.name,
                    modifier = Modifier.padding(start = 6.dp).weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ModuleIcon(listing, colors)
                Column(modifier = Modifier.padding(start = 12.dp)) {
                    Text(listing.name, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    Text(
                        "${listing.trust.label} · ${listing.type.wireValue.replaceFirstChar(Char::uppercase)} · ${listing.version}",
                        modifier = Modifier.padding(top = 2.dp),
                        color = colors.muted,
                        fontSize = 12.sp,
                    )
                }
            }
        }
        item {
            Button(
                onClick = if (installed && openAction != null) onOpen else onInstall,
                enabled = actionEnabled,
                modifier = Modifier.fillMaxWidth().height(44.dp),
                shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.accent,
                    contentColor = Color.White,
                    disabledContainerColor = colors.elevated,
                    disabledContentColor = colors.muted,
                ),
            ) {
                Text(
                    when {
                        installing -> "Downloading..."
                        installed && openAction != null -> "Open ${listing.type.wireValue}"
                        installed -> "Installed"
                        !listing.published -> "Source only"
                        !compatibility.compatible -> "Incompatible"
                        !installable -> "Unavailable"
                        else -> "Install ${listing.type.wireValue}"
                    },
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        item {
            Text(
                listing.summary,
                color = colors.muted,
                fontSize = 13.sp,
            )
        }
        item {
            DetailGroup(colors) {
                DetailRow("Version", listing.version, colors)
                DetailRow("Contract", "v${listing.contractVersion}", colors)
                DetailRow("Android", "API ${listing.minSdk}+", colors)
                DetailRow("Architecture", listing.architectures.joinToString(), colors, last = true)
            }
        }
        item {
            val warning = listing.trust in setOf(MarketplaceTrust.Community, MarketplaceTrust.Unverified)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = if (warning) colors.elevated else colors.accentSoft,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, if (warning) colors.warning else colors.border),
            ) {
                Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.Top) {
                    Icon(
                        if (warning) Icons.Rounded.Warning else Icons.Rounded.Security,
                        contentDescription = null,
                        tint = if (warning) colors.warning else colors.accent,
                    )
                    Column(modifier = Modifier.padding(start = 11.dp)) {
                        Text(listing.trust.label, fontWeight = FontWeight.Bold)
                        Text(
                            if (warning) {
                                "Review the publisher, source, Android permissions, and requested Linkora capabilities before enabling this module."
                            } else {
                                "Trust identifies the publisher. Sensitive capabilities still require explicit approval."
                            },
                            modifier = Modifier.padding(top = 4.dp),
                            color = colors.muted,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
        item {
            DetailGroup(colors) {
                DetailRow("Compatibility", compatibility.reason, colors)
                DetailRow("License", listing.source.license, colors)
                DetailRow(
                    "Source code",
                    listing.source.repository.removePrefix("https://"),
                    colors,
                    icon = Icons.AutoMirrored.Rounded.OpenInNew,
                    last = true,
                )
            }
        }
        if (listing.capabilities.isNotEmpty()) {
            item { DetailSection("Capabilities", listing.capabilities.sorted().joinToString("\n"), colors) }
        }
        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun MarketplaceContributors(
    contributors: List<MarketplaceContributor>,
    colors: MarketplacePalette,
) {
    Column {
        Text("Contributors", fontWeight = FontWeight.Bold)
        Text(
            "${contributors.size} ${if (contributors.size == 1) "person" else "people"} credited by the publisher",
            modifier = Modifier.padding(top = 4.dp),
            color = colors.muted,
            fontSize = 12.sp,
        )
        Column(modifier = Modifier.padding(top = 8.dp)) {
            contributors.forEach { contributor ->
                ContributorRow(contributor, colors)
            }
        }
    }
}

@Composable
private fun ContributorRow(
    contributor: MarketplaceContributor,
    colors: MarketplacePalette,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            modifier = Modifier.size(38.dp),
            color = colors.accentSoft,
            shape = CircleShape,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    contributor.name.take(1).uppercase(),
                    color = colors.accent,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Column(modifier = Modifier.padding(start = 11.dp)) {
            Text(contributor.name, fontWeight = FontWeight.Medium)
            if (contributor.id != contributor.name) {
                Text(contributor.id, color = colors.muted, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun DetailSection(title: String, body: String, colors: MarketplacePalette) {
    Column {
        Text(title, fontWeight = FontWeight.Bold)
        Text(body, modifier = Modifier.padding(top = 7.dp), color = colors.muted, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun DetailGroup(colors: MarketplacePalette, content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = colors.surface,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, colors.border),
    ) { Column(content = { content() }) }
}

@Composable
private fun DetailRow(
    label: String,
    value: String,
    colors: MarketplacePalette,
    icon: ImageVector? = null,
    last: Boolean = false,
) {
    Column {
        Row(modifier = Modifier.fillMaxWidth().padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, modifier = Modifier.width(108.dp), color = colors.muted, fontSize = 12.sp)
            Text(value, modifier = Modifier.weight(1f), fontSize = 12.sp, fontWeight = FontWeight.Medium)
            if (icon != null) Icon(icon, contentDescription = null, modifier = Modifier.size(17.dp), tint = colors.muted)
        }
        if (!last) HorizontalDivider(color = colors.border)
    }
}

@Composable
private fun MarketplaceEmpty(message: String, colors: MarketplacePalette) {
    Box(
        modifier = Modifier.fillMaxWidth().background(colors.surface, RoundedCornerShape(8.dp)).padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(message, color = colors.muted, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
@Suppress("DEPRECATION")
private fun MarketplaceSystemBars(dark: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, dark) {
        val window = (view.context as? Activity)?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        val previousStatusBarColor = window?.statusBarColor
        window?.statusBarColor = if (dark) {
            android.graphics.Color.rgb(18, 17, 16)
        } else {
            android.graphics.Color.rgb(247, 248, 246)
        }
        controller?.isAppearanceLightStatusBars = !dark
        controller?.isAppearanceLightNavigationBars = !dark
        onDispose {
            if (previousStatusBarColor != null) window.statusBarColor = previousStatusBarColor
            controller?.isAppearanceLightStatusBars = true
            controller?.isAppearanceLightNavigationBars = true
        }
    }
}

private fun marketplacePalette(scheme: ColorScheme): MarketplacePalette = MarketplacePalette(
    background = scheme.background,
    surface = scheme.surface,
    elevated = scheme.surfaceVariant,
    text = scheme.onBackground,
    muted = scheme.onSurfaceVariant,
    border = scheme.outlineVariant,
    accent = scheme.primary,
    accentSoft = scheme.primaryContainer,
    success = scheme.secondary,
    warning = Color(0xFFA45B1E),
)
