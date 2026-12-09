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

