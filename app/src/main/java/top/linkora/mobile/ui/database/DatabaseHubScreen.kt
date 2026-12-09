package top.linkora.mobile.ui.database

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.linkora.mobile.database.DatabaseHubSnapshot
import top.linkora.mobile.database.DatabaseMarketplaceSuggestion
import top.linkora.mobile.database.DatabaseModelGuide
import top.linkora.mobile.database.DatabaseProviderCard
import top.linkora.mobile.database.DatabaseProviderHub
import top.linkora.mobile.mariadb.MariaDbRuntimePhase
import top.linkora.mobile.mariadb.MariaDbRuntimeState
import top.linkora.mobile.marketplace.MarketplaceListing
import top.linkora.mobile.project.ProjectKind
import top.linkora.mobile.runtime.RuntimePackState
import top.linkora.mobile.ui.theme.LinkoraTheme

@Composable
fun DatabaseHubScreen(
    snapshot: DatabaseHubSnapshot,
    selectedProjectKind: ProjectKind,
    activeProjectKind: ProjectKind?,
    mariaDbRuntimeState: MariaDbRuntimeState,
    valkeyRuntimeState: top.linkora.mobile.valkey.ValkeyRuntimeState = top.linkora.mobile.valkey.ValkeyRuntimeState(),
    installingMarketplaceIds: Set<String>,
    onBack: () -> Unit,
    onSelectProjectKind: (ProjectKind) -> Unit,
    onOpenSqlite: (ProjectKind) -> Unit,
    onStartMariaDb: () -> Unit,
    onRestartMariaDb: () -> Unit,
    onStopMariaDb: () -> Unit,
    onOpenMariaDbExplorer: () -> Unit,
    onStartValkey: () -> Unit = {},
    onRestartValkey: () -> Unit = {},
    onStopValkey: () -> Unit = {},
    onOpenValkeyExplorer: () -> Unit = {},
    onInstallMarketplaceListing: (MarketplaceListing) -> Unit,
    onOpenMarketplace: () -> Unit,
    onOpenRuntimeManager: () -> Unit,
    onOpenExternalProvider: (DatabaseProviderCard) -> Unit = {},
) {
    BackHandler(onBack = onBack)
    val context = androidx.compose.ui.platform.LocalContext.current
    var selectedEngine by androidx.compose.runtime.remember(selectedProjectKind) {
        androidx.compose.runtime.mutableStateOf(
            top.linkora.mobile.database.ProjectDatabasePreferences.loadEngine(context, selectedProjectKind),
        )
    }
    val sqliteFileName = androidx.compose.runtime.remember(selectedProjectKind) {
        top.linkora.mobile.database.ProjectDatabasePreferences.loadSqliteDatabase(context, selectedProjectKind)
    }
    val sqliteReady = snapshot.readyProviders.any { it.id == DatabaseProviderHub.PROVIDER_SQLITE }
    val mariaDbReady = snapshot.readyProviders.any { it.id == DatabaseProviderHub.PROVIDER_MARIADB }
    val availableEngines = buildList {
        add(top.linkora.mobile.database.ProjectDatabaseEngine.Auto)
        if (sqliteReady) add(top.linkora.mobile.database.ProjectDatabaseEngine.Sqlite)
        if (mariaDbReady) add(top.linkora.mobile.database.ProjectDatabaseEngine.MariaDb)
    }
    val effectiveEngine = top.linkora.mobile.database.ProjectDatabaseEnvironment.resolveEffectiveEngine(
        selected = selectedEngine,
        sqliteReady = sqliteReady,
        mariaDbReady = mariaDbReady,
        mariaDbRunning = mariaDbRuntimeState.isRunning,
    )

    Scaffold(
        containerColor = LinkoraTheme.colors.canvas,
        topBar = {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = LinkoraTheme.colors.surface,
                border = BorderStroke(1.dp, LinkoraTheme.colors.border),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .height(58.dp)
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                    Text(
                        text = "Databases",
                        modifier = Modifier.padding(start = 6.dp).weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    TextButton(onClick = onOpenRuntimeManager) {
                        Text("Runtimes", color = LinkoraTheme.colors.brand, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        },
    ) { scaffoldPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(scaffoldPadding)
                .windowInsetsPadding(WindowInsets.navigationBars),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                HubSectionLabel("Project Scope")
            }
            item {
                ProjectScopeSelectorCard(
                    selectedProjectKind = selectedProjectKind,
                    activeProjectKind = activeProjectKind,
                    onSelectProjectKind = onSelectProjectKind,
                )
            }

            if (selectedProjectKind != ProjectKind.Static && (sqliteReady || mariaDbReady)) {
                item { HubSectionLabel("Active Runtime Engine") }
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = LinkoraTheme.colors.surface,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, LinkoraTheme.colors.border),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                color = LinkoraTheme.colors.actionSurface,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, LinkoraTheme.colors.border),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(3.dp),
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    availableEngines.forEach { engine ->
                                        val isSelected = selectedEngine == engine
                                        Surface(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clickable {
                                                    selectedEngine = engine
                                                    top.linkora.mobile.database.ProjectDatabasePreferences.saveEngine(
                                                        context,
                                                        selectedProjectKind,
                                                        engine,
                                                    )
                                                },
                                            color = if (isSelected) LinkoraTheme.colors.surface else androidx.compose.ui.graphics.Color.Transparent,
                                            shape = RoundedCornerShape(6.dp),
                                            border = if (isSelected) BorderStroke(1.dp, LinkoraTheme.colors.border) else null,
                                        ) {
                                            Text(
                                                text = engine.label,
                                                modifier = Modifier.fillMaxWidth().padding(vertical = 7.dp),
                                                textAlign = TextAlign.Center,
                                                color = if (isSelected) LinkoraTheme.colors.textPrimary else LinkoraTheme.colors.textSecondary,
                                                fontSize = 12.sp,
                                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                                            )
                                        }
                                    }
                                }
                            }
                            Text(
                                text = when (effectiveEngine) {
                                    top.linkora.mobile.database.ProjectDatabaseEngine.Sqlite ->
                                        "DB_CONNECTION=sqlite · DB_DATABASE=$sqliteFileName"
                                    else ->
                                        "DB_CONNECTION=mysql · 127.0.0.1:${mariaDbRuntimeState.credentials?.port ?: 3307}"
                                },
                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = LinkoraTheme.colors.success,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

