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

