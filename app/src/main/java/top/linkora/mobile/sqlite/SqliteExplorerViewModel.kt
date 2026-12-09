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

    fun updateNewDatabaseName(value: String) {
        _uiState.value = _uiState.value.copy(newDatabaseName = value, error = null)
    }

    fun createDatabase() {
        val kind = _uiState.value.projectKind
        val rawName = _uiState.value.newDatabaseName
        cancelActiveJob()
        activeJob = viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                isLoading = true,
                error = null,
                message = null,
            )
            runCatching {
                runInterruptible(Dispatchers.IO) {
                    val created = repository.createDatabase(kind, rawName)
                    val listResult = repository.listDatabases(kind)
                    val tablesResult = repository.listTables(kind, created.relativePath)
                    Triple(created, listResult, tablesResult)
                }
            }.onSuccess { (created, listResult, tablesResult) ->
                _uiState.value = _uiState.value.copy(
                    projectName = listResult.projectName,
                    packInspection = listResult.packInspection,
                    databases = listResult.databases,
                    selectedDatabase = created.relativePath,
                    newDatabaseName = "",
                    tables = tablesResult.tables,
                    tablesLimited = tablesResult.limited,
                    selectedTable = null,
                    tablePreview = null,
                    queryResult = null,
                    allowWrites = false,
                    isLoading = false,
                    message = "Created ${created.relativePath} inside this project.",
                )
            }.onFailure { error ->
                if (error is CancellationException) return@onFailure
                handleFailure(error)
            }
        }
    }

    fun setTab(tab: SqliteExplorerTab) {
        _uiState.value = _uiState.value.copy(tab = tab, error = null)
    }

    fun showAllTables() {
        _uiState.value = _uiState.value.copy(
            selectedTable = null,
            tablePreview = null,
            error = null,
        )
    }

    fun selectTable(tableName: String) {
        val kind = _uiState.value.projectKind
        val dbPath = _uiState.value.selectedDatabase ?: return
        cancelActiveJob()
        activeJob = viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                selectedTable = tableName,
                tablePreview = null,
                isLoading = true,
                error = null,
                message = null,
            )
            runCatching {
                runInterruptible(Dispatchers.IO) {
                    repository.readTable(kind, dbPath, tableName)
                }
            }.onSuccess { preview ->
                _uiState.value = _uiState.value.copy(
                    tablePreview = preview,
                    isLoading = false,
                    message = when {
                        preview.truncated ->
                            "Showing the first ${preview.rows.size} rows of $tableName (${preview.durationMs} ms)."
                        preview.rows.isEmpty() ->
                            "$tableName has no rows (${preview.durationMs} ms)."
                        else ->
                            "Loaded ${preview.rows.size} row${if (preview.rows.size == 1) "" else "s"} from $tableName (${preview.durationMs} ms)."
                    },
                )
            }.onFailure { error ->
                if (error is CancellationException) return@onFailure
                handleFailure(error)
            }
        }
    }

    fun updateQuery(value: String) {
        _uiState.value = _uiState.value.copy(query = value, error = null)
    }

    fun setAllowWrites(enabled: Boolean) {
        _uiState.value = _uiState.value.copy(
            allowWrites = enabled,
            error = null,
            message = if (enabled) {
                "Writes enabled for this database. Standard SQL statements and transactions are allowed."
            } else {
                "Read-only mode active."
            },
        )
    }

    fun runQuery() {
        val state = _uiState.value
        val dbPath = state.selectedDatabase
        if (dbPath == null) {
            _uiState.value = state.copy(error = "Select or create a SQLite database first.")
            return
        }
        val mode = if (state.allowWrites) SqliteAccessMode.ReadWrite else SqliteAccessMode.ReadOnly
        cancelActiveJob()
        activeJob = viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                isLoading = true,
                error = null,
                message = null,
            )
            runCatching {
                runInterruptible(Dispatchers.IO) {
                    val result = repository.runQuery(
                        kind = state.projectKind,
                        relativePath = dbPath,
                        rawSql = state.query,
                        mode = mode,
                    )
                    val refreshedTables = if (mode == SqliteAccessMode.ReadWrite) {
                        runCatching { repository.listTables(state.projectKind, dbPath) }.getOrNull()
                    } else {
                        null
                    }
                    result to refreshedTables
                }
            }.onSuccess { (result, refreshedTables) ->
                _uiState.value = _uiState.value.copy(
                    queryResult = result,
                    tables = refreshedTables?.tables ?: _uiState.value.tables,
                    tablesLimited = refreshedTables?.limited ?: _uiState.value.tablesLimited,
                    isLoading = false,
                    message = result.message,
                )
            }.onFailure { error ->
                if (error is CancellationException) return@onFailure
                handleFailure(error)
            }
        }
    }

    fun stageSqlImport(uri: Uri) {
        val state = _uiState.value
        val fileName = resolveDisplayName(uri)
        val lower = fileName.lowercase(Locale.US)
        val isSql = lower.endsWith(".sql")
        val isBinary = lower.endsWith(".db") || lower.endsWith(".sqlite") || lower.endsWith(".sqlite3")
        if (!isSql && !isBinary) {
            _uiState.value = state.copy(error = "Choose a SQLite .sql, .db, .sqlite, or .sqlite3 file.")
            return
        }
        if (isSql) {
            val selected = state.selectedDatabase
            if (selected == null) {
                _uiState.value = state.copy(
                    error = "Select or create a SQLite database before importing a .sql dump.",
                )
                return
            }
            _uiState.value = state.copy(
                pendingImport = PendingSqliteImport(
                    uri = uri,
                    fileName = fileName,
                    isBinaryFile = false,
                    targetDatabaseName = selected,
                ),
                error = null,
            )
            return
        }

        val defaultTarget = state.selectedDatabase
            ?: runCatching {
                SqlitePathGuard.normalizeRelativePath(fileName, appendDefaultExtension = true)
            }.getOrDefault("imported.db")
        val willOverwrite = matchesExistingDatabase(state.databases, defaultTarget)
        _uiState.value = state.copy(
            pendingImport = PendingSqliteImport(
                uri = uri,
                fileName = fileName,
                isBinaryFile = true,
                targetDatabaseName = defaultTarget,
                willOverwriteExisting = willOverwrite,
            ),
            error = null,
        )
    }

    fun updateImportTargetName(value: String) {
        val state = _uiState.value
        val current = state.pendingImport ?: return
        if (!current.isBinaryFile) return
        _uiState.value = state.copy(
            pendingImport = current.copy(
                targetDatabaseName = value,
                willOverwriteExisting = matchesExistingDatabase(state.databases, value),
            ),
        )
    }

    fun setImportReplace(replace: Boolean) {
        val current = _uiState.value.pendingImport ?: return
        _uiState.value = _uiState.value.copy(
            pendingImport = current.copy(replaceExisting = replace),
        )
    }

    fun dismissSqlImport() {
        _uiState.value = _uiState.value.copy(pendingImport = null)
    }

    fun confirmSqlImport() {
        val state = _uiState.value
        val pending = state.pendingImport ?: return
        if (!pending.isBinaryFile && state.selectedDatabase == null) return
        cancelActiveJob()
        activeJob = viewModelScope.launch {
            val targetLabel = if (pending.isBinaryFile) {
                pending.targetDatabaseName.trim()
            } else {
                requireNotNull(state.selectedDatabase)
            }
            _uiState.value = state.copy(
                pendingImport = null,
                isLoading = true,
                error = null,
                message = "Importing ${pending.fileName} into $targetLabel...",
            )
            runCatching {
                runInterruptible(Dispatchers.IO) {
                    if (pending.isBinaryFile) {
                        val tempFile = copyUriToTempFile(
                            uri = pending.uri,
                            suffix = ".db",
                            maxBytes = SqliteSqlImporter.MAX_BINARY_IMPORT_BYTES,
                            label = "SQLite database",
                        )
                        try {
                            val imported = repository.importDatabaseFile(
                                kind = state.projectKind,
                                destinationRelativePath = targetLabel,
                                stagedFile = tempFile,
                                fileName = pending.fileName,
                                overwriteConfirmed = pending.willOverwriteExisting,
                            )
                            val listResult = repository.listDatabases(state.projectKind)
                            val tablesResult = repository.listTables(state.projectKind, imported.databasePath)
                            val backups = runCatching {
                                repository.listBackups(state.projectKind)
                            }.getOrDefault(emptyList())
                            val backupSuffix = imported.backupName?.let { " Verified backup: $it." }.orEmpty()
                            val msg = "Imported ${imported.fileName} to ${imported.databasePath} " +
                                "(${imported.tableCount} table${if (imported.tableCount == 1) "" else "s"}, " +
                                "${imported.durationMs} ms).$backupSuffix"
                            SqliteImportCompletion(
                                selectedDatabase = imported.databasePath,
                                listResult = listResult,
                                tablesResult = tablesResult,
                                backups = backups,
                                message = msg,
                            )
                        } finally {
                            tempFile.delete()
                        }
                    } else {
                        val dbPath = requireNotNull(state.selectedDatabase)
                        val tempFile = copyUriToTempFile(
                            uri = pending.uri,
                            suffix = ".sql",
                            maxBytes = SqliteSqlImporter.MAX_IMPORT_BYTES,
                            label = "SQL",
                        )
                        try {
                            val imported = repository.importSqlFile(
                                kind = state.projectKind,
                                relativePath = dbPath,
                                sourceFile = tempFile,
                                fileName = pending.fileName,
                                replace = pending.replaceExisting,
                            )
                            val listResult = repository.listDatabases(state.projectKind)
                            val tablesResult = repository.listTables(state.projectKind, dbPath)
                            val backups = runCatching {
                                repository.listBackups(state.projectKind)
                            }.getOrDefault(emptyList())
                            val backupSuffix = imported.backupName?.let { " Verified backup: $it." }.orEmpty()
                            val msg = "Imported ${imported.fileName}: ${imported.statements} statement" +
                                "${if (imported.statements == 1) "" else "s"}, ${imported.tableCount} table" +
                                "${if (imported.tableCount == 1) "" else "s"} (${imported.durationMs} ms).$backupSuffix"
                            SqliteImportCompletion(
                                selectedDatabase = dbPath,
                                listResult = listResult,
                                tablesResult = tablesResult,
                                backups = backups,
                                message = msg,
                            )
                        } finally {
                            tempFile.delete()
                        }
                    }
                }
            }.onSuccess { completion ->
                _uiState.value = _uiState.value.copy(
                    databases = completion.listResult.databases,
                    backups = completion.backups,
                    selectedDatabase = completion.selectedDatabase,
                    tables = completion.tablesResult.tables,
                    tablesLimited = completion.tablesResult.limited,
                    selectedTable = null,
                    tablePreview = null,
                    isLoading = false,
                    message = completion.message,
                )
            }.onFailure { error ->
                if (error is CancellationException) return@onFailure
                handleFailure(error)
            }
        }
    }

    fun requestRestoreBackup(backup: SqliteBackupEntry) {
        val state = _uiState.value
        if (state.selectedDatabase == null) {
            _uiState.value = state.copy(error = "Select a SQLite database to restore into.")
            return
        }
        _uiState.value = state.copy(
            pendingRestoreBackup = backup,
            error = null,
        )
    }

    fun dismissRestoreBackup() {
        _uiState.value = _uiState.value.copy(pendingRestoreBackup = null)
    }

    fun confirmRestoreBackup() {
        val state = _uiState.value
        val backup = state.pendingRestoreBackup ?: return
        val dbPath = state.selectedDatabase ?: return
        cancelActiveJob()
        activeJob = viewModelScope.launch {
            _uiState.value = state.copy(
                pendingRestoreBackup = null,
                isLoading = true,
                error = null,
                message = "Restoring ${backup.name} into $dbPath...",
            )
            runCatching {
                runInterruptible(Dispatchers.IO) {
                    repository.restoreVerifiedBackup(
                        kind = state.projectKind,
                        relativePath = dbPath,
                        backupName = backup.name,
                    )
                    val listResult = repository.listDatabases(state.projectKind)
                    val tablesResult = repository.listTables(state.projectKind, dbPath)
                    val backups = runCatching { repository.listBackups(state.projectKind) }.getOrDefault(emptyList())
                    SqliteImportCompletion(
                        selectedDatabase = dbPath,
                        listResult = listResult,
                        tablesResult = tablesResult,
                        backups = backups,
                        message = "Restored verified backup ${backup.name} into $dbPath.",
                    )
                }
            }.onSuccess { completion ->
                _uiState.value = _uiState.value.copy(
                    databases = completion.listResult.databases,
                    backups = completion.backups,
                    selectedDatabase = completion.selectedDatabase,
                    tables = completion.tablesResult.tables,
                    tablesLimited = completion.tablesResult.limited,
                    selectedTable = null,
                    tablePreview = null,
                    queryResult = null,
                    isLoading = false,
                    message = completion.message,
                )
            }.onFailure { error ->
                if (error is CancellationException) return@onFailure
                handleFailure(error)
            }
        }
    }

    private fun matchesExistingDatabase(
        databases: List<SqliteDatabaseEntry>,
        candidateName: String,
    ): Boolean {
        val normalized = runCatching {
            SqlitePathGuard.normalizeRelativePath(candidateName, appendDefaultExtension = true)
        }.getOrNull() ?: return false
        return databases.any { it.relativePath == normalized }
    }

    private fun resolveDisplayName(uri: Uri): String {
        val resolver = getApplication<Application>().contentResolver
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val value = cursor.getString(0)?.trim().orEmpty()
                if (value.isNotEmpty()) return value
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.trim().orEmpty().ifEmpty { "import.sql" }
    }

    private fun copyUriToTempFile(
        uri: Uri,
        suffix: String,
        maxBytes: Long,
        label: String,
    ): File {
        val app = getApplication<Application>()
        val importDir = File(app.cacheDir, "sqlite-imports").apply {
            check(mkdirs() || isDirectory) { "Temporary SQLite import storage could not be created." }
        }
        val tempFile = File.createTempFile("android-import-", suffix, importDir)
        try {
            val stream = app.contentResolver.openInputStream(uri)
                ?: throw SqliteQueryException("The selected $label file could not be opened.")
            stream.use { input ->
                tempFile.outputStream().use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        total += read
                        if (total > maxBytes) {
                            throw SqliteQueryException(
                                "The $label file must be smaller than ${maxBytes / 1_048_576L} MB.",
                            )
                        }
                        output.write(buffer, 0, read)
                    }
                }
            }
            if (tempFile.length() <= 0L) {
                throw SqliteQueryException("The selected $label file is empty.")
            }
            return tempFile
        } catch (error: Throwable) {
            tempFile.delete()
            throw error
        }
    }

    fun cancelActiveOperation() {
        if (activeJob?.isActive == true) {
            cancelActiveJob()
            _uiState.value = _uiState.value.copy(
                isLoading = false,
                message = "SQLite operation cancelled.",
            )
        }
    }

    private fun cancelActiveJob() {
        activeJob?.cancel()
        activeJob = null
    }

    private fun handleFailure(error: Throwable) {
        val updatedPack = (error as? SqlitePackUnavailableException)?.inspection
            ?: _uiState.value.packInspection
        _uiState.value = _uiState.value.copy(
            packInspection = updatedPack,
            isLoading = false,
            error = error.message?.takeIf(String::isNotBlank)
                ?: "The SQLite operation could not complete.",
        )
    }

    override fun onCleared() {
        cancelActiveJob()
        super.onCleared()
    }
}
