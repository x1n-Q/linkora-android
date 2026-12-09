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

class SqliteExplorerViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = SqliteRepository(application)
    private val _uiState = MutableStateFlow(SqliteExplorerState())
    val uiState = _uiState.asStateFlow()
    private var activeJob: Job? = null

    fun openProject(kind: ProjectKind) {
        val current = _uiState.value
        val changedProject = current.projectKind != kind
        if (changedProject) {
            cancelActiveJob()
            _uiState.value = SqliteExplorerState(
                projectKind = kind,
                allowWrites = false,
            )
        }
        refresh(kind)
    }

    fun refresh(kind: ProjectKind = _uiState.value.projectKind) {
        cancelActiveJob()
        activeJob = viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                projectKind = kind,
                isLoading = true,
                error = null,
            )
            runCatching {
                runInterruptible(Dispatchers.IO) {
                    val listResult = repository.listDatabases(kind)
                    val previousSelection = _uiState.value.selectedDatabase
                    val selectedDb = when {
                        previousSelection != null && listResult.databases.any {
                            it.relativePath == previousSelection
                        } -> previousSelection
                        else -> listResult.databases.firstOrNull()?.relativePath
                    }
                    val tablesResult = if (
                        listResult.packInspection.state == RuntimePackState.Ready &&
                        selectedDb != null
                    ) {
                        repository.listTables(kind, selectedDb)
                    } else {
                        null
                    }
                    val backups = runCatching { repository.listBackups(kind) }.getOrDefault(emptyList())
                    SqliteRefreshSnapshot(listResult, selectedDb, tablesResult, backups)
                }
            }.onSuccess { snapshot ->
                val listResult = snapshot.listResult
                val selectedDb = snapshot.selectedDb
                val tablesResult = snapshot.tablesResult
                val sameDb = selectedDb == _uiState.value.selectedDatabase
                _uiState.value = _uiState.value.copy(
                    projectKind = listResult.projectKind,
                    projectName = listResult.projectName,
                    packInspection = listResult.packInspection,
                    databases = listResult.databases,
                    backups = snapshot.backups,
                    selectedDatabase = selectedDb,
                    tables = tablesResult?.tables.orEmpty(),
                    tablesLimited = tablesResult?.limited ?: false,
                    selectedTable = if (sameDb) _uiState.value.selectedTable else null,
                    tablePreview = if (sameDb) _uiState.value.tablePreview else null,
                    queryResult = if (sameDb) _uiState.value.queryResult else null,
                    allowWrites = if (sameDb) _uiState.value.allowWrites else false,
                    isLoading = false,
                    error = null,
                    message = when {
                        listResult.packInspection.state != RuntimePackState.Ready -> null
                        selectedDb == null -> null
                        tablesResult != null && tablesResult.tables.isEmpty() ->
                            "No tables in $selectedDb yet. Use the SQL tab to create one."
                        else -> null
                    },
                )
            }.onFailure { error ->
                if (error is CancellationException) return@onFailure
                handleFailure(error)
            }
        }
    }

    fun selectDatabase(relativePath: String) {
        val kind = _uiState.value.projectKind
        top.linkora.mobile.database.ProjectDatabasePreferences.saveSqliteDatabase(
            getApplication(),
            kind,
            relativePath,
        )
        cancelActiveJob()
        activeJob = viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                selectedDatabase = relativePath,
                selectedTable = null,
                tablePreview = null,
                queryResult = null,
                allowWrites = false,
                isLoading = true,
                error = null,
                message = null,
            )
            runCatching {
                runInterruptible(Dispatchers.IO) {
                    repository.listTables(kind, relativePath)
                }
            }.onSuccess { result ->
                _uiState.value = _uiState.value.copy(
                    tables = result.tables,
                    tablesLimited = result.limited,
                    isLoading = false,
                    message = if (result.tables.isEmpty()) {
                        "No tables in $relativePath yet."
                    } else {
                        "${result.tables.size} table${if (result.tables.size == 1) "" else "s"} in $relativePath."
                    },
                )
            }.onFailure { error ->
                if (error is CancellationException) return@onFailure
                handleFailure(error)
            }
        }
    }

