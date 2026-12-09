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

    private fun handleImport(body: String): PanelSqliteResult = executeGuarded(
        auditType = PcControlAuditTypes.COMMAND,
        subject = "sqlite:import",
    ) {
        val json = parseBody(body)
        when (json.optString("action")) {
            "begin" -> {
                val kind = parseProjectKind(json.optString("kind"))
                val database = json.optString("database")
                val format = json.optString("format", PcControlSqliteImporter.FORMAT_SQL)
                val upload = importer.begin(
                    kind = kind,
                    database = database,
                    fileName = json.optString("fileName"),
                    totalBytes = json.optLong("totalBytes", -1L),
                    format = format,
                    replace = json.optBoolean("replace", false),
                    overwriteConfirmed = json.optBoolean("overwriteConfirmed", false),
                    confirmImport = json.optBoolean("confirmImport", false),
                )
                val readyLabel = if (upload.format == PcControlSqliteImporter.FORMAT_SQLITE_FILE) {
                    "SQLite database file"
                } else {
                    "SQLite .sql dump"
                }
                PcControlJson.obj(
                    "uploadId" to PcControlJson.string(upload.id),
                    "format" to PcControlJson.string(upload.format),
                    "receivedBytes" to PcControlJson.num(upload.receivedBytes),
                    "totalBytes" to PcControlJson.num(upload.totalBytes),
                    "message" to PcControlJson.string("The phone is ready to receive the $readyLabel."),
                )
            }
            "chunk" -> {
                require(json.optString("encoding") == "base64") {
                    "The SQLite upload encoding is unsupported."
                }
                val content = runCatching {
                    Base64.getMimeDecoder().decode(json.getString("content"))
                }.getOrElse {
                    throw IllegalArgumentException("The SQLite upload data is invalid.")
                }
                val upload = importer.append(
                    id = json.optString("uploadId"),
                    offset = json.optLong("offset", -1L),
                    bytes = content,
                )
                PcControlJson.obj(
                    "uploadId" to PcControlJson.string(upload.id),
                    "format" to PcControlJson.string(upload.format),
                    "receivedBytes" to PcControlJson.num(upload.receivedBytes),
                    "totalBytes" to PcControlJson.num(upload.totalBytes),
                )
            }
            "finish" -> when (val outcome = importer.finish(json.optString("uploadId"))) {
                is SqlitePanelImportOutcome.SqlDump -> {
                    val imported = outcome.result
                    val fields = mutableListOf(
                        "accepted" to PcControlJson.bool(true),
                        "format" to PcControlJson.string(PcControlSqliteImporter.FORMAT_SQL),
                        "database" to PcControlJson.string(imported.databasePath),
                        "fileName" to PcControlJson.string(imported.fileName),
                        "statements" to PcControlJson.num(imported.statements.toLong()),
                        "skippedStatements" to PcControlJson.num(imported.skippedStatements.toLong()),
                        "tableCount" to PcControlJson.num(imported.tableCount.toLong()),
                        "durationMs" to PcControlJson.num(imported.durationMs),
                    )
                    imported.backupName?.let { fields.add("backupName" to PcControlJson.string(it)) }
                    val backupNote = imported.backupName?.let { " Verified backup: $it." }.orEmpty()
                    fields.add(
                        "message" to PcControlJson.string(
                            "Imported ${imported.fileName} into ${imported.databasePath}: " +
                                "${imported.statements} statement${if (imported.statements == 1) "" else "s"}, " +
                                "${imported.tableCount} table${if (imported.tableCount == 1) "" else "s"} ready.$backupNote",
                        ),
                    )
                    PcControlJson.obj(*fields.toTypedArray())
                }
                is SqlitePanelImportOutcome.DatabaseFile -> {
                    val imported = outcome.result
                    val fields = mutableListOf(
                        "accepted" to PcControlJson.bool(true),
                        "format" to PcControlJson.string(PcControlSqliteImporter.FORMAT_SQLITE_FILE),
                        "database" to PcControlJson.string(imported.databasePath),
                        "fileName" to PcControlJson.string(imported.fileName),
                        "overwritten" to PcControlJson.bool(imported.overwritten),
                        "tableCount" to PcControlJson.num(imported.tableCount.toLong()),
                        "sizeBytes" to PcControlJson.num(imported.sizeBytes),
                        "durationMs" to PcControlJson.num(imported.durationMs),
                    )
                    imported.backupName?.let { fields.add("backupName" to PcControlJson.string(it)) }
                    val backupNote = imported.backupName?.let { " Verified backup: $it." }.orEmpty()
                    fields.add(
                        "message" to PcControlJson.string(
                            "Imported ${imported.fileName} to ${imported.databasePath}: " +
                                "${imported.tableCount} table${if (imported.tableCount == 1) "" else "s"} ready.$backupNote",
                        ),
                    )
                    PcControlJson.obj(*fields.toTypedArray())
                }
            }
            else -> throw IllegalArgumentException("Choose a valid SQLite import action.")
        }
    }

    private fun handleBackups(body: String): PanelSqliteResult {
        val json = try {
            parseBody(body)
        } catch (error: IllegalArgumentException) {
            return PanelSqliteResult(
                status = 400,
                body = errorJson("panel_sqlite_invalid", error.message ?: "Invalid SQLite request."),
                auditType = PcControlAuditTypes.REJECTED,
                auditOutcome = PcControlAuditOutcomes.ERROR,
                auditSubject = "sqlite:backups",
            )
        }
        val action = json.optString("action").ifBlank { "list" }
        val isRestore = action == "restore"
        return executeGuarded(
            auditType = if (isRestore) PcControlAuditTypes.COMMAND else PcControlAuditTypes.READ,
            subject = if (isRestore) "sqlite:backups:restore" else "sqlite:backups:list",
        ) {
            val kind = parseProjectKind(json.optString("kind"))
            when (action) {
                "list" -> {
                    val backups = repository.listBackups(kind)
                    PcControlJson.obj(
                        "kind" to PcControlJson.string(kind.id),
                        "backups" to PcControlJson.array(
                            backups.map { entry ->
                                PcControlJson.obj(
                                    "name" to PcControlJson.string(entry.name),
                                    "sizeBytes" to PcControlJson.num(entry.sizeBytes),
                                    "createdAtEpochMs" to PcControlJson.num(entry.createdAtEpochMs),
                                )
                            },
                        ),
                    )
                }
                "restore" -> {
                    if (!json.optBoolean("confirmRestore", false)) {
                        throw SqlitePolicyException(
                            "Confirm backup restore explicitly before overwriting this SQLite database.",
                        )
                    }
                    val database = json.optString("database")
                    val backupName = json.optString("backupName")
                    val durationMs = repository.restoreVerifiedBackup(
                        kind = kind,
                        relativePath = database,
                        backupName = backupName,
                    )
                    PcControlJson.obj(
                        "restored" to PcControlJson.bool(true),
                        "kind" to PcControlJson.string(kind.id),
                        "database" to PcControlJson.string(database),
                        "backupName" to PcControlJson.string(backupName),
                        "durationMs" to PcControlJson.num(durationMs),
                        "message" to PcControlJson.string(
                            "Restored verified backup $backupName into $database ($durationMs ms).",
                        ),
                    )
                }
                else -> throw IllegalArgumentException("Choose a valid SQLite backup action (list or restore).")
            }
        }
    }

    private fun executeGuarded(
        auditType: String,
        subject: String,
        action: () -> String,
    ): PanelSqliteResult = try {
        val responseBody = action()
        PanelSqliteResult(
            status = 200,
            body = responseBody,
            auditType = auditType,
            auditOutcome = PcControlAuditOutcomes.OK,
            auditSubject = subject,
        )
    } catch (error: SqlitePackUnavailableException) {
        PanelSqliteResult(
            status = 409,
            body = PcControlJson.obj(
                "error" to PcControlJson.string("panel_sqlite_unavailable"),
                "packState" to PcControlJson.string(packStateWire(error.inspection.state)),
                "message" to PcControlJson.string(error.inspection.message),
            ),
            auditType = PcControlAuditTypes.REJECTED,
            auditOutcome = PcControlAuditOutcomes.ERROR,
            auditSubject = "$subject:pack_${error.inspection.state.name.lowercase()}",
        )
    } catch (error: SqlitePolicyException) {
        PanelSqliteResult(
            status = 403,
            body = errorJson("panel_sqlite_policy", error.message ?: "SQLite policy blocked this query."),
            auditType = PcControlAuditTypes.REJECTED,
            auditOutcome = PcControlAuditOutcomes.DENIED,
            auditSubject = "$subject:policy",
        )
    } catch (error: SqlitePathException) {
        PanelSqliteResult(
            status = 400,
            body = errorJson("panel_sqlite_path", error.message ?: "Choose a valid project SQLite database."),
            auditType = PcControlAuditTypes.REJECTED,
            auditOutcome = PcControlAuditOutcomes.DENIED,
            auditSubject = "$subject:path",
        )
    } catch (error: SqliteBusyException) {
        val saturated = error.message.orEmpty().contains("Too many", ignoreCase = true)
        PanelSqliteResult(
            status = if (saturated) 429 else 409,
            body = errorJson(
                if (saturated) "panel_sqlite_rate_limited" else "panel_sqlite_busy",
                error.message ?: "SQLite is busy. Try again shortly.",
            ),
            auditType = PcControlAuditTypes.REJECTED,
            auditOutcome = PcControlAuditOutcomes.ERROR,
            auditSubject = "$subject:busy",
        )
    } catch (error: SqliteTimeoutException) {
        PanelSqliteResult(
            status = 504,
            body = errorJson("panel_sqlite_timeout", error.message ?: "The SQLite query timed out."),
            auditType = PcControlAuditTypes.REJECTED,
            auditOutcome = PcControlAuditOutcomes.ERROR,
            auditSubject = "$subject:timeout",
        )
    } catch (error: SqliteQueryException) {
        PanelSqliteResult(
            status = 400,
            body = errorJson("panel_sqlite_query", error.message ?: "SQLite could not run that query."),
            auditType = PcControlAuditTypes.REJECTED,
            auditOutcome = PcControlAuditOutcomes.ERROR,
            auditSubject = "$subject:query",
        )
    } catch (error: IllegalArgumentException) {
        PanelSqliteResult(
            status = 400,
            body = errorJson("panel_sqlite_invalid", error.message ?: "Invalid SQLite request."),
            auditType = PcControlAuditTypes.REJECTED,
            auditOutcome = PcControlAuditOutcomes.ERROR,
            auditSubject = "$subject:invalid",
        )
    } catch (_: Exception) {
        PanelSqliteResult(
            status = 500,
            body = errorJson("panel_sqlite_internal", "The phone could not complete the SQLite operation."),
            auditType = PcControlAuditTypes.REJECTED,
            auditOutcome = PcControlAuditOutcomes.ERROR,
            auditSubject = "$subject:internal",
        )
    }

    private fun parseBody(body: String): JSONObject = runCatching {
        if (body.isBlank()) JSONObject() else JSONObject(body)
    }.getOrElse {
        throw IllegalArgumentException("The SQLite request body was malformed JSON.")
    }

    private fun parseProjectKind(raw: String): ProjectKind =
        ProjectKind.entries.firstOrNull { it.id == raw.trim() }
            ?: throw IllegalArgumentException("Choose a supported project type.")

    private fun packJson(inspection: RuntimePackInspection): String = PcControlJson.obj(
        "state" to PcControlJson.string(packStateWire(inspection.state)),
        "ready" to PcControlJson.bool(inspection.state == RuntimePackState.Ready),
        "version" to PcControlJson.string(inspection.spec.runtimeVersion),
        "message" to PcControlJson.string(inspection.message),
    )

    private fun packStateWire(state: RuntimePackState): String = when (state) {
        RuntimePackState.Ready -> "ready"
        RuntimePackState.Missing -> "missing"
        RuntimePackState.Invalid -> "invalid"
        RuntimePackState.Incompatible -> "incompatible"
        RuntimePackState.Checking -> "checking"
    }

    private fun boundRowPayloads(
        columnsJson: List<String>,
        rows: List<List<String?>>,
    ): Pair<List<String>, Boolean> {
        var payloadBytes = columnsJson.sumOf { it.toByteArray(Charsets.UTF_8).size }
        val encodedRows = mutableListOf<String>()
        var truncated = false
        for (row in rows) {
            if (encodedRows.size >= limits.maxRows) {
                truncated = true
                break
            }
            val encoded = PcControlJson.array(
                row.map { value -> value?.let(PcControlJson::string) ?: "null" },
            )
            val rowBytes = encoded.toByteArray(Charsets.UTF_8).size + 1
            if (payloadBytes + rowBytes > MAX_RESPONSE_PAYLOAD_BYTES) {
                truncated = true
                break
            }
            encodedRows += encoded
            payloadBytes += rowBytes
        }
        return encodedRows to truncated
    }

    private fun errorJson(code: String, message: String): String = PcControlJson.obj(
        "error" to PcControlJson.string(code),
        "message" to PcControlJson.string(message),
    )

    internal companion object {
        const val MAX_RESPONSE_PAYLOAD_BYTES = 36_000
    }
}
