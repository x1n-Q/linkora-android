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

