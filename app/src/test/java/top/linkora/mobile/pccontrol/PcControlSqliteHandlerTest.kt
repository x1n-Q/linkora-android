package top.linkora.mobile.pccontrol

import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import top.linkora.mobile.runtime.RuntimePackInspection
import top.linkora.mobile.runtime.RuntimePackState
import top.linkora.mobile.runtime.RuntimePacks
import top.linkora.mobile.sqlite.SqliteCliExecutor
import top.linkora.mobile.sqlite.SqliteExecutionLimits
import top.linkora.mobile.sqlite.SqliteRepository
import top.linkora.pccontrol.contract.transport.PcControlPaths

class PcControlSqliteHandlerTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun hostSqlite3(): File? {
        val candidates = buildList {
            System.getenv("ANDROID_HOME")?.let { add(File(it, "platform-tools/sqlite3")) }
            System.getenv("PATH")?.split(File.pathSeparator)?.forEach { dir ->
                if (dir.isNotBlank()) add(File(dir, "sqlite3"))
            }
            add(File("/usr/bin/sqlite3"))
        }
        return candidates.firstOrNull { it.isFile && it.canExecute() }
    }

    private fun handlerWithPack(
        inspection: RuntimePackInspection,
        projectRoot: File,
        executable: File? = null,
        limits: SqliteExecutionLimits = SqliteExecutionLimits.REMOTE,
    ): PcControlSqliteHandler {
        val repository = SqliteRepository(
            inspectPackProvider = { inspection },
            projectRootProvider = { projectRoot },
            projectNameProvider = { kind -> "Demo ${kind.id}" },
            tempDirProvider = { tempFolder.newFolder("tmp-${System.nanoTime()}") },
            executor = SqliteCliExecutor(),
            executableProvider = { executable },
        )
        return PcControlSqliteHandler(repository = repository, limits = limits)
    }

    @Test
    fun reportsMissingUntrustedAndUnsupportedPackStatesTruthfully() {
        val projectRoot = tempFolder.newFolder("pack-states")
        val states = listOf(
            RuntimePackState.Missing to "missing",
            RuntimePackState.Invalid to "invalid",
            RuntimePackState.Incompatible to "incompatible",
        )
        for ((state, expectedWire) in states) {
            val handler = handlerWithPack(
                inspection = RuntimePackInspection(
                    spec = RuntimePacks.Sqlite,
                    state = state,
                    message = "State is $expectedWire",
                ),
                projectRoot = projectRoot,
            )

            // List databases succeeds with truthful pack status (ready = false)
            val listRes = handler.handle(PcControlPaths.PANEL_SQLITE_DATABASES, """{"kind":"node"}""")
            assertEquals(200, listRes.status)
            val listJson = JSONObject(listRes.body)
            assertFalse(listJson.getJSONObject("pack").getBoolean("ready"))
            assertEquals(expectedWire, listJson.getJSONObject("pack").getString("state"))

            // Operations return 409 panel_sqlite_unavailable with matching packState
            val createRes = handler.handle(
                PcControlPaths.PANEL_SQLITE_CREATE,
                """{"kind":"node","name":"app.db","confirmCreate":true}""",
            )
            assertEquals(409, createRes.status)
            val errJson = JSONObject(createRes.body)
            assertEquals("panel_sqlite_unavailable", errJson.getString("error"))
            assertEquals(expectedWire, errJson.getString("packState"))
        }
    }

    @Test
    fun enforcesWriteAndCreateConfirmationsReadOnlyDefaultAndProjectScoping() {
        val sqlite3 = hostSqlite3()
        assumeNotNull("Host sqlite3 binary not available", sqlite3)

        val projectRoot = tempFolder.newFolder("remote-project")
        val handler = handlerWithPack(
            inspection = RuntimePackInspection(
                spec = RuntimePacks.Sqlite,
                state = RuntimePackState.Ready,
                message = "SQLite ready",
            ),
            projectRoot = projectRoot,
            executable = sqlite3,
        )

        // Create without confirmCreate is rejected (403)
        val unconfirmedCreate = handler.handle(
            PcControlPaths.PANEL_SQLITE_CREATE,
            """{"kind":"php","name":"app.db"}""",
        )
        assertEquals(403, unconfirmedCreate.status)

        // Create with confirmCreate succeeds and does not expose host filesystem path
        val created = handler.handle(
            PcControlPaths.PANEL_SQLITE_CREATE,
            """{"kind":"php","name":"app.db","confirmCreate":true}""",
        )
        assertEquals(200, created.status)
        assertFalse(created.body.contains(projectRoot.absolutePath))

        // Write query rejected by default (read-only)
        val defaultWrite = handler.handle(
            PcControlPaths.PANEL_SQLITE_QUERY,
            """{"kind":"php","database":"app.db","sql":"CREATE TABLE t(id INTEGER, body TEXT);"}""",
        )
        assertEquals(403, defaultWrite.status)

        // allowWrite=true without writeConfirmed=true rejected (403)
        val unconfirmedWrite = handler.handle(
            PcControlPaths.PANEL_SQLITE_QUERY,
            """{"kind":"php","database":"app.db","sql":"CREATE TABLE t(id INTEGER, body TEXT);","allowWrite":true}""",
        )
        assertEquals(403, unconfirmedWrite.status)

        // allowWrite=true + writeConfirmed=true succeeds
        val confirmedWrite = handler.handle(
            PcControlPaths.PANEL_SQLITE_QUERY,
            """{"kind":"php","database":"app.db","sql":"BEGIN; CREATE TABLE t(id INTEGER PRIMARY KEY, body TEXT); INSERT INTO t(body) VALUES ('hello'), ('world'); COMMIT;","allowWrite":true,"writeConfirmed":true}""",
        )
        assertEquals(200, confirmedWrite.status)

        // List tables and preview rows
        val tablesRes = handler.handle(
            PcControlPaths.PANEL_SQLITE_TABLES,
            """{"kind":"php","database":"app.db"}""",
        )
        assertEquals(200, tablesRes.status)
        assertEquals("t", JSONObject(tablesRes.body).getJSONArray("tables").getJSONObject(0).getString("name"))

        val previewRes = handler.handle(
            PcControlPaths.PANEL_SQLITE_TABLE,
            """{"kind":"php","database":"app.db","table":"t"}""",
        )
        assertEquals(200, previewRes.status)
        assertEquals(2, JSONObject(previewRes.body).getJSONArray("rows").length())

        // Path traversal rejected (400)
        val traversal = handler.handle(
            PcControlPaths.PANEL_SQLITE_TABLES,
            """{"kind":"php","database":"../other.db"}""",
        )
        assertEquals(400, traversal.status)
        assertEquals("panel_sqlite_path", JSONObject(traversal.body).getString("error"))
    }

    @Test
    fun enforcesRemoteResponsePayloadSizeCap() {
        val sqlite3 = hostSqlite3()
        assumeNotNull("Host sqlite3 binary not available", sqlite3)

        val projectRoot = tempFolder.newFolder("payload-project")
        val handler = handlerWithPack(
            inspection = RuntimePackInspection(
                spec = RuntimePacks.Sqlite,
                state = RuntimePackState.Ready,
                message = "SQLite ready",
            ),
            projectRoot = projectRoot,
            executable = sqlite3,
        )

        assertEquals(
            200,
            handler.handle(
                PcControlPaths.PANEL_SQLITE_CREATE,
                """{"kind":"static","name":"big.db","confirmCreate":true}""",
            ).status,
        )
        val setupSql = buildString {
            append("BEGIN; CREATE TABLE big(a TEXT, b TEXT, c TEXT, d TEXT); ")
            append("WITH RECURSIVE cnt(x) AS (VALUES(1) UNION ALL SELECT x+1 FROM cnt WHERE x<100) ")
            append("INSERT INTO big SELECT printf('%0160d', x), printf('%0160d', x), printf('%0160d', x), printf('%0160d', x) FROM cnt; COMMIT;")
        }
        assertEquals(
            200,
            handler.handle(
                PcControlPaths.PANEL_SQLITE_QUERY,
                JSONObject()
                    .put("kind", "static")
                    .put("database", "big.db")
                    .put("sql", setupSql)
                    .put("allowWrite", true)
                    .put("writeConfirmed", true)
                    .toString(),
            ).status,
        )

        val preview = handler.handle(
            PcControlPaths.PANEL_SQLITE_TABLE,
            """{"kind":"static","database":"big.db","table":"big"}""",
        )
        assertEquals(200, preview.status)
        assertTrue(
            "Serialized response must stay safely below PcControlTransport.MAX_RESPONSE_BYTES",
            preview.body.toByteArray(Charsets.UTF_8).size <= PcControlSqliteHandler.MAX_RESPONSE_PAYLOAD_BYTES + 2_048,
        )
        assertTrue(JSONObject(preview.body).getBoolean("truncated"))
    }

    @Test
    fun supportsConfirmedChunkedRemoteSqlImportWithReplaceAndRejectsUnconfirmed() {
        val sqlite3 = hostSqlite3()
        assumeNotNull("Host sqlite3 binary not available", sqlite3)

        val projectRoot = tempFolder.newFolder("import-remote-project")
        val importTmpDir = tempFolder.newFolder("tmp-import")
        val repository = SqliteRepository(
            inspectPackProvider = {
                RuntimePackInspection(
                    spec = RuntimePacks.Sqlite,
                    state = RuntimePackState.Ready,
                    message = "SQLite ready",
                )
            },
            projectRootProvider = { projectRoot },
            projectNameProvider = { "Demo" },
            tempDirProvider = { importTmpDir },
            executor = SqliteCliExecutor(),
            executableProvider = { sqlite3 },
        )
        val handler = PcControlSqliteHandler(
            repository = repository,
            importer = PcControlSqliteImporter(repository, tempFolder.newFolder("chunk-dir")),
        )

        assertEquals(
            200,
            handler.handle(
                PcControlPaths.PANEL_SQLITE_CREATE,
                """{"kind":"node","name":"shop.db","confirmCreate":true}""",
            ).status,
        )

        val sqlBytes = """
            BEGIN TRANSACTION;
            CREATE TABLE products(id INTEGER PRIMARY KEY, title TEXT NOT NULL);
            INSERT INTO products(title) VALUES ('Coffee'), ('Tea');
            COMMIT;
        """.trimIndent().toByteArray(Charsets.UTF_8)

        // Unconfirmed begin rejected (403)
        val unconfirmed = handler.handle(
            PcControlPaths.PANEL_SQLITE_IMPORT,
            JSONObject()
                .put("action", "begin")
                .put("kind", "node")
                .put("database", "shop.db")
                .put("fileName", "seed.sql")
                .put("totalBytes", sqlBytes.size)
                .toString(),
        )
        assertEquals(403, unconfirmed.status)

        // Traversal path rejected (400)
        val traversal = handler.handle(
            PcControlPaths.PANEL_SQLITE_IMPORT,
            JSONObject()
                .put("action", "begin")
                .put("kind", "node")
                .put("database", "../escape.db")
                .put("fileName", "seed.sql")
                .put("totalBytes", sqlBytes.size)
                .put("confirmImport", true)
                .toString(),
        )
        assertEquals(400, traversal.status)

        // Confirmed begin + two chunks + finish succeeds
        val begin = handler.handle(
            PcControlPaths.PANEL_SQLITE_IMPORT,
            JSONObject()
                .put("action", "begin")
                .put("kind", "node")
                .put("database", "shop.db")
                .put("fileName", "seed.sql")
                .put("totalBytes", sqlBytes.size)
                .put("replace", true)
                .put("confirmImport", true)
                .toString(),
        )
        assertEquals(200, begin.status)
        val uploadId = JSONObject(begin.body).getString("uploadId")

        val split = sqlBytes.size / 2
        val chunk1 = sqlBytes.copyOfRange(0, split)
        val chunk2 = sqlBytes.copyOfRange(split, sqlBytes.size)

        assertEquals(
            200,
            handler.handle(
                PcControlPaths.PANEL_SQLITE_IMPORT,
                JSONObject()
                    .put("action", "chunk")
                    .put("uploadId", uploadId)
                    .put("offset", 0)
                    .put("encoding", "base64")
                    .put("content", java.util.Base64.getEncoder().encodeToString(chunk1))
                    .toString(),
            ).status,
        )
        // Out-of-order offset rejected (400)
        assertEquals(
            400,
            handler.handle(
                PcControlPaths.PANEL_SQLITE_IMPORT,
                JSONObject()
                    .put("action", "chunk")
                    .put("uploadId", uploadId)
                    .put("offset", 0)
                    .put("encoding", "base64")
                    .put("content", java.util.Base64.getEncoder().encodeToString(chunk2))
                    .toString(),
            ).status,
        )
        assertEquals(
            200,
            handler.handle(
                PcControlPaths.PANEL_SQLITE_IMPORT,
                JSONObject()
                    .put("action", "chunk")
                    .put("uploadId", uploadId)
                    .put("offset", split)
                    .put("encoding", "base64")
                    .put("content", java.util.Base64.getEncoder().encodeToString(chunk2))
                    .toString(),
            ).status,
        )

        val finished = handler.handle(
            PcControlPaths.PANEL_SQLITE_IMPORT,
            JSONObject()
                .put("action", "finish")
                .put("uploadId", uploadId)
                .toString(),
        )
        assertEquals(200, finished.status)
        val finishedJson = JSONObject(finished.body)
        assertTrue(finishedJson.getBoolean("accepted"))
        assertEquals(1, finishedJson.getInt("tableCount"))
        assertFalse(finished.body.contains(projectRoot.absolutePath))

        val preview = handler.handle(
            PcControlPaths.PANEL_SQLITE_TABLE,
            """{"kind":"node","database":"shop.db","table":"products"}""",
        )
        assertEquals(200, preview.status)
        assertEquals(2, JSONObject(preview.body).getJSONArray("rows").length())
    }

    @Test
    fun supportsRemoteBinaryImportOverwriteBackupAndRestore() {
        val sqlite3 = hostSqlite3()
        assumeNotNull("Host sqlite3 binary not available", sqlite3)

        val projectRoot = tempFolder.newFolder("bin-remote-project")
        val stagingRoot = tempFolder.newFolder("bin-staging-project")
        val importTmpDir = tempFolder.newFolder("bin-tmp-import")
        val repository = SqliteRepository(
            inspectPackProvider = {
                RuntimePackInspection(
                    spec = RuntimePacks.Sqlite,
                    state = RuntimePackState.Ready,
                    message = "SQLite ready",
                )
            },
            projectRootProvider = { projectRoot },
            projectNameProvider = { "Demo" },
            tempDirProvider = { importTmpDir },
            executor = SqliteCliExecutor(),
            executableProvider = { sqlite3 },
        )
        val stagingRepo = SqliteRepository(
            inspectPackProvider = {
                RuntimePackInspection(
                    spec = RuntimePacks.Sqlite,
                    state = RuntimePackState.Ready,
                    message = "SQLite ready",
                )
            },
            projectRootProvider = { stagingRoot },
            projectNameProvider = { "Staging" },
            tempDirProvider = { importTmpDir },
            executor = SqliteCliExecutor(),
            executableProvider = { sqlite3 },
        )
        val handler = PcControlSqliteHandler(
            repository = repository,
            importer = PcControlSqliteImporter(repository, tempFolder.newFolder("bin-chunk-dir")),
        )

        // Create original database with initial row
        assertEquals(
            200,
            handler.handle(
                PcControlPaths.PANEL_SQLITE_CREATE,
                """{"kind":"static","name":"app.db","confirmCreate":true}""",
            ).status,
        )
        assertEquals(
            200,
            handler.handle(
                PcControlPaths.PANEL_SQLITE_QUERY,
                JSONObject()
                    .put("kind", "static")
                    .put("database", "app.db")
                    .put("sql", "CREATE TABLE orig(id INTEGER PRIMARY KEY, v TEXT); INSERT INTO orig VALUES (1, 'before');")
                    .put("allowWrite", true)
                    .put("writeConfirmed", true)
                    .toString(),
            ).status,
        )

        // Prepare valid replacement binary SQLite file
        stagingRepo.createDatabase(top.linkora.mobile.project.ProjectKind.Static, "next.db")
        stagingRepo.runQuery(
            kind = top.linkora.mobile.project.ProjectKind.Static,
            relativePath = "next.db",
            rawSql = "CREATE TABLE next_tbl(id INTEGER PRIMARY KEY, label TEXT); INSERT INTO next_tbl VALUES (7, 'after');",
            mode = top.linkora.mobile.sqlite.SqliteAccessMode.ReadWrite,
        )
        val stagedBackup = stagingRepo.createVerifiedBackup(top.linkora.mobile.project.ProjectKind.Static, "next.db")
        val binaryBytes = top.linkora.mobile.sqlite.SqlitePathGuard
            .resolveExistingBackup(stagingRoot, stagedBackup.name)
            .readBytes()

        // 1. Overwrite without overwriteConfirmed=true fails fast (403)
        val deniedOverwrite = handler.handle(
            PcControlPaths.PANEL_SQLITE_IMPORT,
            JSONObject()
                .put("action", "begin")
                .put("kind", "static")
                .put("database", "app.db")
                .put("fileName", "next.db")
                .put("totalBytes", binaryBytes.size)
                .put("format", "sqlite_file")
                .put("confirmImport", true)
                .put("overwriteConfirmed", false)
                .toString(),
        )
        assertEquals(403, deniedOverwrite.status)

        // 2. Overwrite with overwriteConfirmed=true succeeds and returns backupName
        val begin = handler.handle(
            PcControlPaths.PANEL_SQLITE_IMPORT,
            JSONObject()
                .put("action", "begin")
                .put("kind", "static")
                .put("database", "app.db")
                .put("fileName", "next.db")
                .put("totalBytes", binaryBytes.size)
                .put("format", "sqlite_file")
                .put("confirmImport", true)
                .put("overwriteConfirmed", true)
                .toString(),
        )
        assertEquals(200, begin.status)
        val uploadId = JSONObject(begin.body).getString("uploadId")
        val chunkSize = 4096
        var offset = 0
        while (offset < binaryBytes.size) {
            val end = minOf(binaryBytes.size, offset + chunkSize)
            val slice = binaryBytes.copyOfRange(offset, end)
            val chunkRes = handler.handle(
                PcControlPaths.PANEL_SQLITE_IMPORT,
                JSONObject()
                    .put("action", "chunk")
                    .put("uploadId", uploadId)
                    .put("offset", offset)
                    .put("encoding", "base64")
                    .put("content", java.util.Base64.getEncoder().encodeToString(slice))
                    .toString(),
            )
            assertEquals(200, chunkRes.status)
            offset = end
        }
        val finishRes = handler.handle(
            PcControlPaths.PANEL_SQLITE_IMPORT,
            JSONObject().put("action", "finish").put("uploadId", uploadId).toString(),
        )
        assertEquals(200, finishRes.status)
        val finishJson = JSONObject(finishRes.body)
        assertTrue(finishJson.getBoolean("accepted"))
        assertTrue(finishJson.getBoolean("overwritten"))
        val backupName = finishJson.getString("backupName")
        assertTrue(backupName.endsWith(".db"))

        // Verify replacement table is live
        val afterPreview = handler.handle(
            PcControlPaths.PANEL_SQLITE_TABLE,
            """{"kind":"static","database":"app.db","table":"next_tbl"}""",
        )
        assertEquals(200, afterPreview.status)
        assertEquals("after", JSONObject(afterPreview.body).getJSONArray("rows").getJSONArray(0).getString(1))

        // 3. List backups through PANEL_SQLITE_BACKUPS
        val listBackups = handler.handle(
            PcControlPaths.PANEL_SQLITE_BACKUPS,
            """{"kind":"static","action":"list"}""",
        )
        assertEquals(200, listBackups.status)
        val backupsArray = JSONObject(listBackups.body).getJSONArray("backups")
        assertEquals(1, backupsArray.length())
        assertEquals(backupName, backupsArray.getJSONObject(0).getString("name"))

        // 4. Restore requires confirmRestore=true (403 otherwise)
        val unconfirmedRestore = handler.handle(
            PcControlPaths.PANEL_SQLITE_BACKUPS,
            JSONObject()
                .put("kind", "static")
                .put("action", "restore")
                .put("database", "app.db")
                .put("backupName", backupName)
                .toString(),
        )
        assertEquals(403, unconfirmedRestore.status)

        // 5. Confirmed restore brings back original data intact
        val restored = handler.handle(
            PcControlPaths.PANEL_SQLITE_BACKUPS,
            JSONObject()
                .put("kind", "static")
                .put("action", "restore")
                .put("database", "app.db")
                .put("backupName", backupName)
                .put("confirmRestore", true)
                .toString(),
        )
        assertEquals(200, restored.status)
        assertTrue(JSONObject(restored.body).getBoolean("restored"))

        val restoredPreview = handler.handle(
            PcControlPaths.PANEL_SQLITE_TABLE,
            """{"kind":"static","database":"app.db","table":"orig"}""",
        )
        assertEquals(200, restoredPreview.status)
        assertEquals("before", JSONObject(restoredPreview.body).getJSONArray("rows").getJSONArray(0).getString(1))
    }
}
