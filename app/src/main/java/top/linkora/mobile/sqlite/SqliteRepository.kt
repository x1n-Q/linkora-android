package top.linkora.mobile.sqlite

import android.content.Context
import java.io.File
import java.nio.file.Files
import top.linkora.mobile.project.ProjectKind
import top.linkora.mobile.project.ProjectWorkspaceManager
import top.linkora.mobile.runtime.RuntimePackInspection
import top.linkora.mobile.runtime.RuntimePackState

data class SqliteDatabaseListResult(
    val projectKind: ProjectKind,
    val projectName: String,
    val packInspection: RuntimePackInspection,
    val databases: List<SqliteDatabaseEntry>,
)

data class SqliteTableInfo(
    val name: String,
    val type: String,
)

data class SqliteTablesResult(
    val databasePath: String,
    val tables: List<SqliteTableInfo>,
    val limited: Boolean,
    val durationMs: Long,
)

data class SqliteColumnInfo(
    val name: String,
    val type: String,
)

data class SqliteTablePreview(
    val databasePath: String,
    val tableName: String,
    val columns: List<SqliteColumnInfo>,
    val rows: List<List<String?>>,
    val truncated: Boolean,
    val durationMs: Long,
)

data class SqliteQueryResult(
    val databasePath: String,
    val columns: List<String>,
    val rows: List<List<String?>>,
    val truncated: Boolean,
    val durationMs: Long,
    val readOnly: Boolean,
    val message: String,
)

/**
 * Core SQLite workflow coordinator integrating the verified code-free SQLite
 * runtime pack with Linkora's project-scoped storage and safety policies.
 */
class SqliteRepository(
    private val inspectPackProvider: () -> RuntimePackInspection,
    private val projectRootProvider: (ProjectKind) -> File,
    private val projectNameProvider: (ProjectKind) -> String,
    private val tempDirProvider: () -> File,
    private val executor: SqliteCliExecutor = SqliteCliExecutor(),
    private val executableProvider: (RuntimePackInspection) -> File? = { it.installation?.executable },
) {
    constructor(context: Context) : this(
        inspectPackProvider = { SqliteBinary.inspect(context.applicationContext) },
        projectRootProvider = { kind ->
            ProjectWorkspaceManager(context.applicationContext).sqliteWorkspaceDirectory(kind)
        },
        projectNameProvider = { kind ->
            ProjectWorkspaceManager(context.applicationContext).sqliteProjectName(kind)
        },
        tempDirProvider = { File(context.applicationContext.cacheDir, "sqlite-tmp") },
        executor = sharedExecutor,
    )

    fun inspectPack(): RuntimePackInspection = inspectPackProvider()

    fun listDatabases(kind: ProjectKind): SqliteDatabaseListResult {
        val inspection = inspectPack()
        val root = projectRootProvider(kind)
        val databases = SqlitePathGuard.listDatabases(root)
        return SqliteDatabaseListResult(
            projectKind = kind,
            projectName = projectNameProvider(kind),
            packInspection = inspection,
            databases = databases,
        )
    }

    fun createDatabase(
        kind: ProjectKind,
        rawName: String,
        limits: SqliteExecutionLimits = SqliteExecutionLimits.LOCAL,
    ): SqliteDatabaseEntry {
        val executable = requireExecutable()
        val root = projectRootProvider(kind)
        val prepared = SqlitePathGuard.prepareNewDatabase(root, rawName)
        val parent = prepared.file.parentFile
            ?: throw SqlitePathException("Project database storage folder is invalid.")
        if (!parent.isDirectory) {
            check(parent.mkdirs() || parent.isDirectory) {
                "The project database folder could not be created."
            }
        }
        if (Files.isSymbolicLink(parent.toPath())) {
            throw SqlitePathException("Symbolic links are not permitted in project storage.")
        }

        executor.execute(
            executable = executable,
            databaseFile = prepared.file,
            sql = "PRAGMA journal_mode = WAL; PRAGMA user_version = 0;",
            mode = SqliteAccessMode.ReadWrite,
            tempDirectory = tempDirProvider(),
            limits = limits,
        )

        val verified = SqlitePathGuard.resolveExistingDatabase(root, prepared.relativePath)
        return SqliteDatabaseEntry(
            relativePath = verified.relativePath,
            name = verified.file.name,
            sizeBytes = verified.file.length(),
            lastModifiedEpochMs = verified.file.lastModified(),
        )
    }

    fun listTables(
        kind: ProjectKind,
        relativePath: String,
        limits: SqliteExecutionLimits = SqliteExecutionLimits.LOCAL,
    ): SqliteTablesResult {
        val executable = requireExecutable()
        val resolved = SqlitePathGuard.resolveExistingDatabase(projectRootProvider(kind), relativePath)
        val raw = executor.execute(
            executable = executable,
            databaseFile = resolved.file,
            sql = """
                SELECT name, type
                FROM sqlite_master
                WHERE type IN ('table', 'view') AND name NOT LIKE 'sqlite_%'
                ORDER BY type ASC, name ASC
                LIMIT ${MAX_TABLES + 1};
            """.trimIndent(),
            mode = SqliteAccessMode.ReadOnly,
            tempDirectory = tempDirProvider(),
            limits = limits.copy(maxRows = MAX_TABLES + 1),
        )
        val allTables = raw.rows.mapNotNull { row ->
            val name = row.getOrNull(0)?.takeIf(String::isNotEmpty) ?: return@mapNotNull null
            val type = row.getOrNull(1).orEmpty().ifBlank { "table" }
            SqliteTableInfo(name = name, type = type)
        }
        val limited = allTables.size > MAX_TABLES || raw.truncated
        return SqliteTablesResult(
            databasePath = resolved.relativePath,
            tables = allTables.take(MAX_TABLES),
            limited = limited,
            durationMs = raw.durationMs,
        )
    }

    fun readTable(
        kind: ProjectKind,
        relativePath: String,
        tableName: String,
        limits: SqliteExecutionLimits = SqliteExecutionLimits.LOCAL,
    ): SqliteTablePreview {
        val executable = requireExecutable()
        val resolved = SqlitePathGuard.resolveExistingDatabase(projectRootProvider(kind), relativePath)
        val cleanName = validateTableName(tableName)
        val tempDir = tempDirProvider()

        val existsRaw = executor.execute(
            executable = executable,
            databaseFile = resolved.file,
            sql = """
                SELECT name
                FROM sqlite_master
                WHERE type IN ('table', 'view') AND name = ${quoteSqlString(cleanName)}
                LIMIT 1;
            """.trimIndent(),
            mode = SqliteAccessMode.ReadOnly,
            tempDirectory = tempDir,
            limits = limits,
        )
        if (existsRaw.rows.isEmpty()) {
            throw SqliteQueryException("That table or view does not exist in ${resolved.relativePath}.")
        }

        val infoRaw = executor.execute(
            executable = executable,
            databaseFile = resolved.file,
            sql = "PRAGMA table_info(${quoteSqlIdentifier(cleanName)});",
            mode = SqliteAccessMode.ReadOnly,
            tempDirectory = tempDir,
            limits = limits.copy(maxRows = limits.maxColumns + 1),
        )
        val nameIdx = infoRaw.columns.indexOf("name").takeIf { it >= 0 } ?: 1
        val typeIdx = infoRaw.columns.indexOf("type").takeIf { it >= 0 } ?: 2
        val schemaColumns = infoRaw.rows.mapNotNull { row ->
            val colName = row.getOrNull(nameIdx) ?: return@mapNotNull null
            val colType = row.getOrNull(typeIdx).orEmpty()
            SqliteColumnInfo(name = colName, type = colType)
        }

        val rowsRaw = executor.execute(
            executable = executable,
            databaseFile = resolved.file,
            sql = "SELECT * FROM ${quoteSqlIdentifier(cleanName)} LIMIT ${limits.maxRows + 1};",
            mode = SqliteAccessMode.ReadOnly,
            tempDirectory = tempDir,
            limits = limits,
        )

        val visibleColumns = if (schemaColumns.isNotEmpty()) {
            schemaColumns.take(limits.maxColumns)
        } else {
            rowsRaw.columns.take(limits.maxColumns).map { SqliteColumnInfo(it, "") }
        }
        val columnsTruncated = schemaColumns.size > limits.maxColumns || rowsRaw.truncated

        val mappedRows = if (rowsRaw.rows.isEmpty()) {
            emptyList()
        } else if (rowsRaw.columns == visibleColumns.map(SqliteColumnInfo::name)) {
            rowsRaw.rows
        } else {
            val colIndexByName = rowsRaw.columns.withIndex().associate { it.value to it.index }
            rowsRaw.rows.map { row ->
                visibleColumns.map { col ->
                    colIndexByName[col.name]?.let { idx -> row.getOrNull(idx) }
                }
            }
        }

        return SqliteTablePreview(
            databasePath = resolved.relativePath,
            tableName = cleanName,
            columns = visibleColumns,
            rows = mappedRows,
            truncated = columnsTruncated,
            durationMs = rowsRaw.durationMs,
        )
    }

    fun runQuery(
        kind: ProjectKind,
        relativePath: String,
        rawSql: String,
        mode: SqliteAccessMode = SqliteAccessMode.ReadOnly,
        limits: SqliteExecutionLimits = SqliteExecutionLimits.LOCAL,
    ): SqliteQueryResult {
        val executable = requireExecutable()
        val resolved = SqlitePathGuard.resolveExistingDatabase(projectRootProvider(kind), relativePath)
        val validatedSql = SqliteQueryPolicy.validate(rawSql, mode)
        val raw = executor.execute(
            executable = executable,
            databaseFile = resolved.file,
            sql = validatedSql,
            mode = mode,
            tempDirectory = tempDirProvider(),
            limits = limits,
        )
        val message = when {
            raw.rows.isNotEmpty() && raw.truncated ->
                "Showing the first ${raw.rows.size} rows (${raw.durationMs} ms)."
            raw.rows.isNotEmpty() ->
                "Returned ${raw.rows.size} row${if (raw.rows.size == 1) "" else "s"} (${raw.durationMs} ms)."
            mode == SqliteAccessMode.ReadWrite ->
                "Statement executed (${raw.durationMs} ms)."
            else ->
                "Query returned no rows (${raw.durationMs} ms)."
        }
        return SqliteQueryResult(
            databasePath = resolved.relativePath,
            columns = raw.columns,
            rows = raw.rows,
            truncated = raw.truncated,
            durationMs = raw.durationMs,
            readOnly = mode == SqliteAccessMode.ReadOnly,
            message = message,
        )
    }

    fun listBackups(kind: ProjectKind): List<SqliteBackupEntry> =
        SqlitePathGuard.listBackups(projectRootProvider(kind))

    fun createVerifiedBackup(
        kind: ProjectKind,
        relativePath: String,
        timeoutMs: Long = SqliteCliExecutor.DEFAULT_IMPORT_TIMEOUT_MS,
    ): SqliteBackupEntry {
        val executable = requireExecutable()
        val projectRoot = projectRootProvider(kind)
        val resolved = SqlitePathGuard.resolveExistingDatabase(projectRoot, relativePath)
        val tempDir = tempDirProvider()
        val backupFile = SqlitePathGuard.prepareBackupFile(projectRoot, resolved.relativePath)
        try {
            executor.backupDatabase(
                executable = executable,
                sourceDatabase = resolved.file,
                destinationBackup = backupFile,
                tempDirectory = tempDir,
                timeoutMs = timeoutMs,
            )
            executor.checkIntegrity(
                executable = executable,
                databaseFile = backupFile,
                tempDirectory = tempDir,
            )
            return SqliteBackupEntry(
                name = backupFile.name,
                sizeBytes = backupFile.length(),
                createdAtEpochMs = backupFile.lastModified(),
            )
        } catch (error: Throwable) {
            backupFile.delete()
            throw error
        }
    }

    fun restoreVerifiedBackup(
        kind: ProjectKind,
        relativePath: String,
        backupName: String,
        timeoutMs: Long = SqliteCliExecutor.DEFAULT_IMPORT_TIMEOUT_MS,
    ): Long {
        val executable = requireExecutable()
        val projectRoot = projectRootProvider(kind)
        val resolved = SqlitePathGuard.resolveExistingDatabase(projectRoot, relativePath)
        val backupFile = SqlitePathGuard.resolveExistingBackup(projectRoot, backupName)
        val tempDir = tempDirProvider()
        // Validate backup integrity before modifying the active database.
        executor.checkIntegrity(
            executable = executable,
            databaseFile = backupFile,
            tempDirectory = tempDir,
        )
        val durationMs = executor.restoreDatabase(
            executable = executable,
            targetDatabase = resolved.file,
            sourceBackupOrStaged = backupFile,
            tempDirectory = tempDir,
            timeoutMs = timeoutMs,
        )
        executor.checkIntegrity(
            executable = executable,
            databaseFile = resolved.file,
            tempDirectory = tempDir,
        )
        return durationMs
    }

    fun importDatabaseFile(
        kind: ProjectKind,
        destinationRelativePath: String,
        stagedFile: File,
        fileName: String,
        overwriteConfirmed: Boolean = false,
        timeoutMs: Long = SqliteCliExecutor.DEFAULT_IMPORT_TIMEOUT_MS,
    ): SqliteFileImportResult {
        val executable = requireExecutable()
        val cleanFileName = SqliteSqlImporter.validateSqliteBinaryFile(stagedFile, fileName)
        val projectRoot = projectRootProvider(kind)
        val tempDir = tempDirProvider()

        // Stage validation: verify full SQLite integrity before touching any project DB.
        executor.checkIntegrity(
            executable = executable,
            databaseFile = stagedFile,
            tempDirectory = tempDir,
        )

        val normalizedPath = SqlitePathGuard.normalizeRelativePath(
            destinationRelativePath,
            appendDefaultExtension = true,
        )
        val existing = runCatching {
            SqlitePathGuard.resolveExistingDatabase(projectRoot, normalizedPath)
        }.getOrNull()

        if (existing != null) {
            if (!overwriteConfirmed) {
                throw SqlitePolicyException(
                    "A database named $normalizedPath already exists. Confirm overwrite explicitly to back it up and replace it.",
                )
            }
            val backup = createVerifiedBackup(kind, existing.relativePath, timeoutMs)
            val backupFile = SqlitePathGuard.resolveExistingBackup(projectRoot, backup.name)
            val durationMs = try {
                val elapsed = executor.restoreDatabase(
                    executable = executable,
                    targetDatabase = existing.file,
                    sourceBackupOrStaged = stagedFile,
                    tempDirectory = tempDir,
                    timeoutMs = timeoutMs,
                )
                executor.checkIntegrity(
                    executable = executable,
                    databaseFile = existing.file,
                    tempDirectory = tempDir,
                )
                elapsed
            } catch (importError: Throwable) {
                val importDetail = importError.message?.takeIf(String::isNotBlank)
                    ?: importError.javaClass.simpleName
                val recoveryError = try {
                    executor.restoreDatabase(
                        executable = executable,
                        targetDatabase = existing.file,
                        sourceBackupOrStaged = backupFile,
                        tempDirectory = tempDir,
                        timeoutMs = timeoutMs,
                    )
                    executor.checkIntegrity(
                        executable = executable,
                        databaseFile = existing.file,
                        tempDirectory = tempDir,
                    )
                    null
                } catch (rollbackFailure: Throwable) {
                    rollbackFailure
                }
                if (recoveryError == null) {
                    throw SqliteImportRecoveryException(
                        message = "Import into ${existing.relativePath} failed ($importDetail). " +
                            "Restored and verified the original database from backup ${backup.name}.",
                        importError = importError,
                        recoveryError = null,
                        backupName = backup.name,
                    )
                } else {
                    val recoveryDetail = recoveryError.message?.takeIf(String::isNotBlank)
                        ?: recoveryError.javaClass.simpleName
                    throw SqliteImportRecoveryException(
                        message = "Import into ${existing.relativePath} failed ($importDetail), " +
                            "and automatic recovery from backup ${backup.name} failed ($recoveryDetail). " +
                            "Recovery could not be verified; do not assume ${existing.relativePath} is intact. " +
                            "Inspect or manually restore backup ${backup.name}.",
                        importError = importError,
                        recoveryError = recoveryError,
                        backupName = backup.name,
                    )
                }
            }
            val tableCount = countTables(executable, existing.file, tempDir)
            return SqliteFileImportResult(
                databasePath = existing.relativePath,
                fileName = cleanFileName,
                overwritten = true,
                backupName = backup.name,
                tableCount = tableCount,
                sizeBytes = existing.file.length(),
                durationMs = durationMs,
            )
        } else {
            val prepared = SqlitePathGuard.prepareNewDatabase(projectRoot, normalizedPath)
            val parent = prepared.file.parentFile
                ?: throw SqlitePathException("Project database storage folder is invalid.")
            if (!parent.isDirectory) {
                check(parent.mkdirs() || parent.isDirectory) {
                    "The project database folder could not be created."
                }
            }
            if (Files.isSymbolicLink(parent.toPath())) {
                throw SqlitePathException("Symbolic links are not permitted in project storage.")
            }
            val durationMs = try {
                executor.execute(
                    executable = executable,
                    databaseFile = prepared.file,
                    sql = "PRAGMA journal_mode = WAL; PRAGMA user_version = 0;",
                    mode = SqliteAccessMode.ReadWrite,
                    tempDirectory = tempDir,
                    limits = SqliteExecutionLimits.LOCAL,
                )
                val elapsed = executor.restoreDatabase(
                    executable = executable,
                    targetDatabase = prepared.file,
                    sourceBackupOrStaged = stagedFile,
                    tempDirectory = tempDir,
                    timeoutMs = timeoutMs,
                )
                executor.checkIntegrity(
                    executable = executable,
                    databaseFile = prepared.file,
                    tempDirectory = tempDir,
                )
                elapsed
            } catch (error: Throwable) {
                prepared.file.delete()
                throw error
            }
            val verified = SqlitePathGuard.resolveExistingDatabase(projectRoot, prepared.relativePath)
            val tableCount = countTables(executable, verified.file, tempDir)
            return SqliteFileImportResult(
                databasePath = verified.relativePath,
                fileName = cleanFileName,
                overwritten = false,
                backupName = null,
                tableCount = tableCount,
                sizeBytes = verified.file.length(),
                durationMs = durationMs,
            )
        }
    }

    fun importSqlFile(
        kind: ProjectKind,
        relativePath: String,
        sourceFile: File,
        fileName: String,
        replace: Boolean = false,
        timeoutMs: Long = SqliteCliExecutor.DEFAULT_IMPORT_TIMEOUT_MS,
    ): SqliteImportResult {
        val executable = requireExecutable()
        val cleanFileName = SqliteSqlImporter.validateFileName(fileName)
        if (!sourceFile.isFile || sourceFile.length() <= 0L) {
            throw SqliteQueryException("The selected .sql file is empty.")
        }
        if (sourceFile.length() > SqliteSqlImporter.MAX_IMPORT_BYTES) {
            throw SqliteQueryException(
                "The SQL file must be smaller than ${SqliteSqlImporter.MAX_IMPORT_BYTES / 1_048_576L} MB.",
            )
        }

        val resolved = SqlitePathGuard.resolveExistingDatabase(projectRootProvider(kind), relativePath)
        val tempDir = tempDirProvider()

        val backupName = if (replace) {
            createVerifiedBackup(kind, resolved.relativePath, timeoutMs).name
        } else {
            null
        }
        val dropStatements = if (replace) {
            collectDropStatements(executable, resolved.file, tempDir)
        } else {
            emptyList()
        }

        val (preparedFile, stats) = SqliteSqlImporter.writeScriptToTempFile(
            sourceFile = sourceFile,
            tempDir = tempDir,
            dropStatements = dropStatements,
        )
        val durationMs = try {
            executor.executeScriptFile(
                executable = executable,
                databaseFile = resolved.file,
                scriptFile = preparedFile,
                tempDirectory = tempDir,
                timeoutMs = timeoutMs,
            )
        } finally {
            preparedFile.delete()
        }

        val tableCount = countTables(executable, resolved.file, tempDir)
        return SqliteImportResult(
            databasePath = resolved.relativePath,
            fileName = cleanFileName,
            statements = stats.statements,
            skippedStatements = stats.skippedStatements,
            tableCount = tableCount,
            durationMs = durationMs,
            backupName = backupName,
        )
    }

    private fun collectDropStatements(
        executable: File,
        databaseFile: File,
        tempDir: File,
    ): List<String> {
        val raw = executor.execute(
            executable = executable,
            databaseFile = databaseFile,
            sql = """
                SELECT type, name
                FROM sqlite_master
                WHERE type IN ('view', 'trigger', 'table') AND name NOT LIKE 'sqlite_%'
                ORDER BY CASE type WHEN 'view' THEN 0 WHEN 'trigger' THEN 1 ELSE 2 END, name ASC;
            """.trimIndent(),
            mode = SqliteAccessMode.ReadOnly,
            tempDirectory = tempDir,
            limits = SqliteExecutionLimits.LOCAL.copy(maxRows = 1_000),
        )
        return raw.rows.mapNotNull { row ->
            val type = row.getOrNull(0)?.lowercase() ?: return@mapNotNull null
            val name = row.getOrNull(1)?.takeIf(String::isNotEmpty) ?: return@mapNotNull null
            val keyword = when (type) {
                "view" -> "VIEW"
                "trigger" -> "TRIGGER"
                "table" -> "TABLE"
                else -> return@mapNotNull null
            }
            "DROP $keyword IF EXISTS ${quoteSqlIdentifier(name)};"
        }
    }

    private fun countTables(
        executable: File,
        databaseFile: File,
        tempDir: File,
    ): Int {
        val raw = executor.execute(
            executable = executable,
            databaseFile = databaseFile,
            sql = """
                SELECT COUNT(*) AS count
                FROM sqlite_master
                WHERE type IN ('table', 'view') AND name NOT LIKE 'sqlite_%';
            """.trimIndent(),
            mode = SqliteAccessMode.ReadOnly,
            tempDirectory = tempDir,
            limits = SqliteExecutionLimits.LOCAL,
        )
        return raw.rows.firstOrNull()?.firstOrNull()?.toIntOrNull() ?: 0
    }

    private fun requireExecutable(): File {
        val inspection = inspectPack()
        val executable = executableProvider(inspection)
        if (inspection.state != RuntimePackState.Ready || executable == null) {
            throw SqlitePackUnavailableException(inspection)
        }
        return executable
    }

    companion object {
        const val MAX_TABLES = 200
        private val sharedExecutor = SqliteCliExecutor()

        fun validateTableName(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.length > 128 || '\u0000' in trimmed) {
                throw SqliteQueryException("Choose a valid SQLite table.")
            }
            return trimmed
        }

        private fun quoteSqlIdentifier(identifier: String): String =
            "\"${identifier.replace("\"", "\"\"")}\""

        private fun quoteSqlString(value: String): String =
            "'${value.replace("'", "''")}'"
    }
}
