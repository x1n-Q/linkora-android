package top.linkora.mobile.database

import android.content.Context
import java.io.File
import top.linkora.mobile.mariadb.MariaDbCredentialStore
import top.linkora.mobile.mariadb.MariaDbRuntimeStatus
import top.linkora.mobile.mariadb.putMariaDbEnvironment
import top.linkora.mobile.project.ProjectKind
import top.linkora.mobile.runtime.RuntimePackState
import top.linkora.mobile.runtime.RuntimePacks
import top.linkora.mobile.sqlite.SqliteBinary

enum class ProjectDatabaseEngine(
    val wireValue: String,
    val label: String,
) {
    Auto("auto", "Auto"),
    Sqlite("sqlite", "SQLite"),
    MariaDb("mariadb", "MariaDB");

    companion object {
        fun fromWireValue(raw: String?): ProjectDatabaseEngine =
            entries.firstOrNull { it.wireValue.equals(raw, ignoreCase = true) } ?: Auto
    }
}

object ProjectDatabasePreferences {
    private const val PREFS_NAME = "linkora_project_database_prefs"
    private const val DEFAULT_SQLITE_FILE = "app.db"

    fun loadEngine(context: Context, kind: ProjectKind): ProjectDatabaseEngine {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return ProjectDatabaseEngine.fromWireValue(prefs.getString("engine_${kind.id}", null))
    }

    fun saveEngine(context: Context, kind: ProjectKind, engine: ProjectDatabaseEngine) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString("engine_${kind.id}", engine.wireValue).apply()
    }

    fun loadSqliteDatabase(context: Context, kind: ProjectKind): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString("sqlite_db_${kind.id}", null)
            ?.takeIf(String::isNotBlank)
            ?: DEFAULT_SQLITE_FILE
    }

    fun saveSqliteDatabase(context: Context, kind: ProjectKind, relativePath: String) {
        val normalized = relativePath.trim().trimStart('/')
        if (normalized.isEmpty()) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString("sqlite_db_${kind.id}", normalized).apply()
    }
}

data class ResolvedProjectDatabaseConfig(
    val selectedEngine: ProjectDatabaseEngine,
    val effectiveEngine: ProjectDatabaseEngine,
    val sqliteReady: Boolean,
    val mariaDbReady: Boolean,
    val mariaDbRunning: Boolean,
    val sqliteDatabaseFile: File,
    val sqliteBinaryPath: String?,
)

object ProjectDatabaseEnvironment {
    private val sqliteExtensions = setOf("db", "sqlite", "sqlite3")

    fun resolve(
        context: Context,
        projectKind: ProjectKind,
        projectDir: File,
    ): ResolvedProjectDatabaseConfig {
        val appContext = context.applicationContext
        val selected = ProjectDatabasePreferences.loadEngine(appContext, projectKind)
        val sqliteInspection = SqliteBinary.inspect(appContext)
        val mariaDbInspection = RuntimePacks.inspectMariaDb(appContext)
        val sqliteReady = sqliteInspection.state == RuntimePackState.Ready
        val mariaDbReady = mariaDbInspection.state == RuntimePackState.Ready
        val mariaDbRunning = MariaDbRuntimeStatus.state.value.isRunning

        val effective = resolveEffectiveEngine(
            selected = selected,
            sqliteReady = sqliteReady,
            mariaDbReady = mariaDbReady,
            mariaDbRunning = mariaDbRunning,
        )

        val preferredSqliteName = ProjectDatabasePreferences.loadSqliteDatabase(appContext, projectKind)
        val sqliteFile = resolveSqliteFile(projectDir, preferredSqliteName)

        return ResolvedProjectDatabaseConfig(
            selectedEngine = selected,
            effectiveEngine = effective,
            sqliteReady = sqliteReady,
            mariaDbReady = mariaDbReady,
            mariaDbRunning = mariaDbRunning,
            sqliteDatabaseFile = sqliteFile,
            sqliteBinaryPath = sqliteInspection.installation?.executable?.absolutePath,
        )
    }

    internal fun resolveEffectiveEngine(
        selected: ProjectDatabaseEngine,
        sqliteReady: Boolean,
        mariaDbReady: Boolean,
        mariaDbRunning: Boolean,
    ): ProjectDatabaseEngine = when (selected) {
        ProjectDatabaseEngine.Sqlite -> ProjectDatabaseEngine.Sqlite
        ProjectDatabaseEngine.MariaDb -> ProjectDatabaseEngine.MariaDb
        ProjectDatabaseEngine.Auto -> when {
            mariaDbReady && mariaDbRunning -> ProjectDatabaseEngine.MariaDb
            sqliteReady -> ProjectDatabaseEngine.Sqlite
            mariaDbReady -> ProjectDatabaseEngine.MariaDb
            else -> ProjectDatabaseEngine.Sqlite
        }
    }

    internal fun resolveSqliteFile(projectDir: File, preferredName: String): File {
        val preferred = File(projectDir, preferredName)
        if (preferred.exists()) return preferred
        val discovered = projectDir.listFiles()
            ?.asSequence()
            ?.filter { it.isFile && it.extension.lowercase() in sqliteExtensions }
            ?.sortedBy { it.name.lowercase() }
            ?.firstOrNull()
        return discovered ?: preferred
    }
}

fun MutableMap<String, String>.putProjectDatabaseEnvironment(
    context: Context,
    projectKind: ProjectKind,
    projectDir: File,
) {
    val resolved = ProjectDatabaseEnvironment.resolve(context, projectKind, projectDir)
    val sqlitePath = resolved.sqliteDatabaseFile.absolutePath

    // Always expose SQLite paths so any project can open project-scoped SQLite databases directly.
    put("LINKORA_SQLITE_DIR", projectDir.absolutePath)
    put("LINKORA_SQLITE_DB", sqlitePath)
    put("SQLITE_DB_PATH", sqlitePath)
    put("SQLITE_DATABASE", sqlitePath)
    resolved.sqliteBinaryPath?.let { put("LINKORA_SQLITE_BIN", it) }

    // Always expose explicit MYSQL_* credentials when MariaDB is installed.
    if (resolved.mariaDbReady) {
        val credentials = MariaDbCredentialStore.load(context)
        put("MYSQL_HOST", credentials.host)
        put("MYSQL_TCP_PORT", credentials.port.toString())
        put("MYSQL_DATABASE", credentials.database)
        put("MYSQL_USER", credentials.username)
        put("MYSQL_PASSWORD", credentials.password)
    }

    // Always expose explicit VALKEY_* and REDIS_* credentials when Valkey is installed.
    val valkeyInspection = RuntimePacks.inspectValkey(context)
    if (valkeyInspection.state == RuntimePackState.Ready) {
        putAll(top.linkora.mobile.valkey.ValkeyCredentialStore.load(context).environmentVariables())
    }

    when (resolved.effectiveEngine) {
        ProjectDatabaseEngine.Sqlite -> {
            put("DB_CONNECTION", "sqlite")
            put("DB_DRIVER", "sqlite")
            put("DB_DATABASE", sqlitePath)
            put("DATABASE_URL", "sqlite:///$sqlitePath")
            remove("DB_HOST")
            remove("DB_PORT")
            remove("DB_USERNAME")
            remove("DB_PASSWORD")
        }

        ProjectDatabaseEngine.MariaDb, ProjectDatabaseEngine.Auto -> {
            putMariaDbEnvironment(context)
            val credentials = MariaDbCredentialStore.load(context)
            put("DB_CONNECTION", "mysql")
            put("DB_DRIVER", "mariadb")
            put(
                "DATABASE_URL",
                "mysql://${credentials.username}:${credentials.password}@${credentials.host}:${credentials.port}/${credentials.database}",
            )
        }
    }
}
