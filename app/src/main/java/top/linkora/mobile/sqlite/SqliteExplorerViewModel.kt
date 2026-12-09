package top.linkora.mobile.sqlite

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import top.linkora.mobile.project.ProjectKind
import top.linkora.mobile.runtime.RuntimePackInspection
import top.linkora.mobile.runtime.RuntimePackState
import top.linkora.mobile.runtime.RuntimePacks

enum class SqliteExplorerTab {
    Tables,
    Sql,
}

data class PendingSqliteImport(
    val uri: Uri,
    val fileName: String,
    val isBinaryFile: Boolean = false,
    val targetDatabaseName: String = "",
    val replaceExisting: Boolean = false,
    val willOverwriteExisting: Boolean = false,
)

data class SqliteExplorerState(
    val projectKind: ProjectKind = ProjectKind.Static,
    val projectName: String = "",
    val packInspection: RuntimePackInspection = RuntimePackInspection(
        spec = RuntimePacks.Sqlite,
        state = RuntimePackState.Checking,
        message = "Checking SQLite...",
    ),
    val tab: SqliteExplorerTab = SqliteExplorerTab.Tables,
    val databases: List<SqliteDatabaseEntry> = emptyList(),
    val backups: List<SqliteBackupEntry> = emptyList(),
    val selectedDatabase: String? = null,
    val newDatabaseName: String = "",
    val tables: List<SqliteTableInfo> = emptyList(),
    val tablesLimited: Boolean = false,
    val selectedTable: String? = null,
    val tablePreview: SqliteTablePreview? = null,
    val query: String = "SELECT name, type FROM sqlite_master WHERE type IN ('table', 'view') ORDER BY name;",
    val allowWrites: Boolean = false,
    val queryResult: SqliteQueryResult? = null,
    val pendingImport: PendingSqliteImport? = null,
    val pendingRestoreBackup: SqliteBackupEntry? = null,
    val isLoading: Boolean = false,
    val error: String? = null,
    val message: String? = null,
) {
    val isPackReady: Boolean
        get() = packInspection.state == RuntimePackState.Ready
}

private data class SqliteRefreshSnapshot(
    val listResult: SqliteDatabaseListResult,
    val selectedDb: String?,
    val tablesResult: SqliteTablesResult?,
    val backups: List<SqliteBackupEntry>,
)

private data class SqliteImportCompletion(
    val selectedDatabase: String,
    val listResult: SqliteDatabaseListResult,
    val tablesResult: SqliteTablesResult,
    val backups: List<SqliteBackupEntry>,
    val message: String,
)

