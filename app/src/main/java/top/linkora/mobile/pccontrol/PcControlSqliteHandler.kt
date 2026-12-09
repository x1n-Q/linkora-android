package top.linkora.mobile.pccontrol

import android.content.Context
import java.io.File
import java.util.Base64
import org.json.JSONObject
import top.linkora.mobile.project.ProjectKind
import top.linkora.mobile.runtime.RuntimePackInspection
import top.linkora.mobile.runtime.RuntimePackState
import top.linkora.mobile.sqlite.SqliteAccessMode
import top.linkora.mobile.sqlite.SqliteBusyException
import top.linkora.mobile.sqlite.SqliteExecutionLimits
import top.linkora.mobile.sqlite.SqlitePackUnavailableException
import top.linkora.mobile.sqlite.SqlitePathException
import top.linkora.mobile.sqlite.SqlitePolicyException
import top.linkora.mobile.sqlite.SqliteQueryException
import top.linkora.mobile.sqlite.SqliteRepository
import top.linkora.mobile.sqlite.SqliteTimeoutException
import top.linkora.pccontrol.contract.transport.PcControlAuditOutcomes
import top.linkora.pccontrol.contract.transport.PcControlAuditTypes
import top.linkora.pccontrol.contract.transport.PcControlJson
import top.linkora.pccontrol.contract.transport.PcControlPaths

internal data class PanelSqliteResult(
    val status: Int,
    val body: String,
    val auditType: String,
    val auditOutcome: String,
    val auditSubject: String,
)

/**
 * Handles authenticated Server Management panel routes for project-scoped SQLite
 * databases.
 *
 * Security invariants:
 * - Never exposes raw Android filesystem paths (project-relative paths only).
 * - Defaults all SQL queries to read-only (`allowWrite = false`).
 * - Requires both `allowWrite = true` and `writeConfirmed = true` for writes,
 *   `confirmCreate = true` for database creation, and `confirmImport = true`
 *   for `.sql` dump imports.
 * - Bounds rows, columns, execution timeout, concurrency, and serialized JSON
 *   payload size (<= 36 KB, strictly below `PcControlTransport.MAX_RESPONSE_BYTES`).
 */
internal class PcControlSqliteHandler(
    private val repository: SqliteRepository,
    private val limits: SqliteExecutionLimits = SqliteExecutionLimits.REMOTE,
    private val importer: PcControlSqliteImporter = PcControlSqliteImporter(
        repository = repository,
        importDirectory = File(System.getProperty("java.io.tmpdir", "/tmp"), "linkora-sqlite-imports"),
    ),
) {
    constructor(context: Context) : this(
        repository = SqliteRepository(context.applicationContext),
        limits = SqliteExecutionLimits.REMOTE,
        importer = PcControlSqliteImporter(
            repository = SqliteRepository(context.applicationContext),
            importDirectory = File(context.applicationContext.cacheDir, "sqlite-imports"),
        ),
    )

    fun handle(path: String, body: String): PanelSqliteResult = when (path) {
        PcControlPaths.PANEL_SQLITE_DATABASES -> handleListDatabases(body)
        PcControlPaths.PANEL_SQLITE_CREATE -> handleCreateDatabase(body)
        PcControlPaths.PANEL_SQLITE_TABLES -> handleListTables(body)
        PcControlPaths.PANEL_SQLITE_TABLE -> handleReadTable(body)
        PcControlPaths.PANEL_SQLITE_QUERY -> handleRunQuery(body)
        PcControlPaths.PANEL_SQLITE_IMPORT -> handleImport(body)
        PcControlPaths.PANEL_SQLITE_BACKUPS -> handleBackups(body)
        else -> PanelSqliteResult(
            status = 404,
            body = errorJson("panel_not_found", "Unknown SQLite panel route."),
            auditType = PcControlAuditTypes.REJECTED,
            auditOutcome = PcControlAuditOutcomes.ERROR,
            auditSubject = "sqlite:not_found",
        )
    }

    private fun handleListDatabases(body: String): PanelSqliteResult = executeGuarded(
        auditType = PcControlAuditTypes.READ,
        subject = "sqlite:databases",
    ) {
        val json = parseBody(body)
        val kind = parseProjectKind(json.optString("kind"))
        val result = repository.listDatabases(kind)
        val inspection = result.packInspection
        PcControlJson.obj(
            "kind" to PcControlJson.string(result.projectKind.id),
            "projectName" to PcControlJson.string(result.projectName),
            "pack" to packJson(inspection),
            "databases" to PcControlJson.array(
                result.databases.map { entry ->
                    PcControlJson.obj(
                        "path" to PcControlJson.string(entry.relativePath),
                        "name" to PcControlJson.string(entry.name),
                        "sizeBytes" to PcControlJson.num(entry.sizeBytes),
                        "lastModifiedEpochMs" to PcControlJson.num(entry.lastModifiedEpochMs),
                    )
                },
            ),
        )
    }

    private fun handleCreateDatabase(body: String): PanelSqliteResult = executeGuarded(
        auditType = PcControlAuditTypes.COMMAND,
        subject = "sqlite:create",
    ) {
        val json = parseBody(body)
        val kind = parseProjectKind(json.optString("kind"))
        val confirmCreate = json.optBoolean("confirmCreate", false)
        if (!confirmCreate) {
            throw SqlitePolicyException(
                "Confirm database creation explicitly before creating a new SQLite file.",
            )
        }
        val name = json.optString("name")
        val created = repository.createDatabase(kind = kind, rawName = name, limits = limits)
        PcControlJson.obj(
            "created" to PcControlJson.bool(true),
            "kind" to PcControlJson.string(kind.id),
            "path" to PcControlJson.string(created.relativePath),
            "name" to PcControlJson.string(created.name),
            "sizeBytes" to PcControlJson.num(created.sizeBytes),
            "message" to PcControlJson.string("Created ${created.relativePath} in ${kind.id} project."),
        )
    }

    private fun handleListTables(body: String): PanelSqliteResult = executeGuarded(
        auditType = PcControlAuditTypes.READ,
        subject = "sqlite:tables",
    ) {
        val json = parseBody(body)
        val kind = parseProjectKind(json.optString("kind"))
        val database = json.optString("database")
        val result = repository.listTables(kind = kind, relativePath = database, limits = limits)
        PcControlJson.obj(
            "kind" to PcControlJson.string(kind.id),
            "database" to PcControlJson.string(result.databasePath),
            "tables" to PcControlJson.array(
                result.tables.map { table ->
                    PcControlJson.obj(
                        "name" to PcControlJson.string(table.name),
                        "type" to PcControlJson.string(table.type),
                    )
                },
            ),
            "limited" to PcControlJson.bool(result.limited),
            "durationMs" to PcControlJson.num(result.durationMs),
        )
    }

    private fun handleReadTable(body: String): PanelSqliteResult = executeGuarded(
        auditType = PcControlAuditTypes.READ,
        subject = "sqlite:table",
    ) {
        val json = parseBody(body)
        val kind = parseProjectKind(json.optString("kind"))
        val database = json.optString("database")
        val table = json.optString("table")
        val preview = repository.readTable(
            kind = kind,
            relativePath = database,
            tableName = table,
            limits = limits,
        )
        val columnsJson = preview.columns.map { col ->
            PcControlJson.obj(
                "name" to PcControlJson.string(col.name),
                "type" to PcControlJson.string(col.type),
            )
        }
        val (boundedRows, payloadTruncated) = boundRowPayloads(
            columnsJson = columnsJson,
            rows = preview.rows,
        )
        PcControlJson.obj(
            "kind" to PcControlJson.string(kind.id),
            "database" to PcControlJson.string(preview.databasePath),
            "table" to PcControlJson.string(preview.tableName),
            "columns" to PcControlJson.array(columnsJson),
            "rows" to PcControlJson.array(boundedRows),
            "truncated" to PcControlJson.bool(preview.truncated || payloadTruncated),
            "rowLimit" to PcControlJson.num(limits.maxRows.toLong()),
            "columnLimit" to PcControlJson.num(limits.maxColumns.toLong()),
            "durationMs" to PcControlJson.num(preview.durationMs),
        )
    }

    private fun handleRunQuery(body: String): PanelSqliteResult {
        val json = try {
            parseBody(body)
        } catch (error: IllegalArgumentException) {
            return PanelSqliteResult(
                status = 400,
                body = errorJson("panel_sqlite_invalid", error.message ?: "Invalid SQLite request."),
                auditType = PcControlAuditTypes.REJECTED,
                auditOutcome = PcControlAuditOutcomes.ERROR,
                auditSubject = "sqlite:query",
            )
        }
        val allowWrite = json.optBoolean("allowWrite", false)
        val writeConfirmed = json.optBoolean("writeConfirmed", false)
        val auditType = if (allowWrite) PcControlAuditTypes.COMMAND else PcControlAuditTypes.READ
        return executeGuarded(
            auditType = auditType,
            subject = if (allowWrite) "sqlite:query:write" else "sqlite:query:read",
        ) {
            val kind = parseProjectKind(json.optString("kind"))
            val database = json.optString("database")
            val sql = json.optString("sql")
            if (allowWrite && !writeConfirmed) {
                throw SqlitePolicyException(
                    "Confirm write mode explicitly before running SQLite write statements.",
                )
            }
            val mode = if (allowWrite) SqliteAccessMode.ReadWrite else SqliteAccessMode.ReadOnly
            val result = repository.runQuery(
                kind = kind,
                relativePath = database,
                rawSql = sql,
                mode = mode,
                limits = limits,
            )
            val columnsJson = result.columns.map(PcControlJson::string)
            val (boundedRows, payloadTruncated) = boundRowPayloads(
                columnsJson = columnsJson,
                rows = result.rows,
            )
            PcControlJson.obj(
                "kind" to PcControlJson.string(kind.id),
                "database" to PcControlJson.string(result.databasePath),
                "readOnly" to PcControlJson.bool(result.readOnly),
                "columns" to PcControlJson.array(columnsJson),
                "rows" to PcControlJson.array(boundedRows),
                "truncated" to PcControlJson.bool(result.truncated || payloadTruncated),
                "rowLimit" to PcControlJson.num(limits.maxRows.toLong()),
                "columnLimit" to PcControlJson.num(limits.maxColumns.toLong()),
                "durationMs" to PcControlJson.num(result.durationMs),
                "message" to PcControlJson.string(result.message),
            )
        }
    }

