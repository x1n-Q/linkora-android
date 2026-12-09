package top.linkora.mobile.runtime

import android.content.Context
import android.system.Os
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import top.linkora.mobile.database.DatabaseProviderHub
import top.linkora.mobile.mariadb.MariaDbRuntimeState
import top.linkora.mobile.marketplace.MarketplaceCatalogParser
import top.linkora.mobile.marketplace.MarketplaceRuntimeBridge
import top.linkora.mobile.marketplace.MarketplaceUiState
import top.linkora.mobile.pccontrol.PcControlSessionStore
import top.linkora.mobile.pccontrol.PcControlTransportController
import top.linkora.mobile.project.ProjectKind
import top.linkora.mobile.project.ProjectWorkspaceManager
import top.linkora.mobile.sqlite.SqliteAccessMode
import top.linkora.mobile.sqlite.SqlitePathException
import top.linkora.mobile.sqlite.SqlitePolicyException
import top.linkora.mobile.sqlite.SqliteRepository
import top.linkora.pccontrol.contract.transport.PcControlPaths
import top.linkora.pccontrol.contract.transport.PcControlRelay

/**
 * Physical-device / Android instrumentation QA for the user-facing SQLite
 * workflow integrated into Linkora Core and the Server Management panel.
 *
 * Uses disposable project database files inside the isolated QA app sandbox and
 * removes all disposable files after every test.
 */
class SqliteCoreWorkflowDeviceTest {
    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun coreRuntimePackManagerVerifiesInstalledSqlitePackAndLaunchesExecutable() {
        val inspection = RuntimePackManager(context).inspect(RuntimePacks.Sqlite)
        assertEquals(
            "Expected verified SQLite pack to be Ready, got ${inspection.state}: ${inspection.message}",
            RuntimePackState.Ready,
            inspection.state,
        )
        assertEquals("SQLite", inspection.spec.displayName)
        assertEquals("top.linkora.runtime.sqlite", inspection.spec.packageName)
        val executable = inspection.installation?.executable
        assertNotNull("Verified SQLite executable must be resolved", executable)
        assertTrue(executable!!.isFile && executable.canExecute())

        // Verify real Core launch through SqliteRepository on a disposable sandbox root
        val disposableRoot = File(context.cacheDir, "qa-sqlite-core-${System.nanoTime()}").apply {
            assertTrue(mkdirs())
        }
        val outsideDir = File(context.cacheDir, "qa-sqlite-outside-${System.nanoTime()}").apply {
            assertTrue(mkdirs())
        }
        try {
            val outsideDb = File(outsideDir, "other.db").apply { writeText("not-allowed") }
            val symlinkEscape = File(disposableRoot, "escape.db")
            Os.symlink(outsideDb.absolutePath, symlinkEscape.absolutePath)

            val repo = SqliteRepository(
                inspectPackProvider = { RuntimePacks.inspectSqlite(context) },
                projectRootProvider = { disposableRoot },
                projectNameProvider = { "Disposable QA Project" },
                tempDirProvider = { File(context.cacheDir, "sqlite-tmp") },
            )

            // Create database inside authorized project root
            val created = repo.createDatabase(ProjectKind.Static, "qa_demo")
            assertEquals("qa_demo.db", created.relativePath)
            assertTrue(created.sizeBytes >= 4_096L)

            // Reject traversal and symlink escape
            try {
                repo.listTables(ProjectKind.Static, "../other.db")
                fail("Expected SqlitePathException for traversal")
            } catch (_: SqlitePathException) {
                // expected
            }
            try {
                repo.listTables(ProjectKind.Static, "escape.db")
                fail("Expected SqlitePathException for symlink escape")
            } catch (_: SqlitePathException) {
                // expected
            }

            // Read-only blocks writes
            try {
                repo.runQuery(
                    kind = ProjectKind.Static,
                    relativePath = "qa_demo.db",
                    rawSql = "CREATE TABLE blocked(id INTEGER);",
                    mode = SqliteAccessMode.ReadOnly,
                )
                fail("Expected SqlitePolicyException in read-only mode")
            } catch (_: SqlitePolicyException) {
                // expected
            }

            // Write mode supports DDL, DML, COMMIT, ROLLBACK, and persistence
            repo.runQuery(
                kind = ProjectKind.Static,
                relativePath = "qa_demo.db",
                rawSql = """
                    BEGIN;
                    CREATE TABLE notes(id INTEGER PRIMARY KEY, body TEXT NOT NULL);
                    INSERT INTO notes(body) VALUES ('persisted-one'), ('persisted-two');
                    COMMIT;
                """.trimIndent(),
                mode = SqliteAccessMode.ReadWrite,
            )
            repo.runQuery(
                kind = ProjectKind.Static,
                relativePath = "qa_demo.db",
                rawSql = "BEGIN; INSERT INTO notes(body) VALUES ('rolled-back'); ROLLBACK;",
                mode = SqliteAccessMode.ReadWrite,
            )

            // Verify table listing, preview, and persisted read-only query
            val tables = repo.listTables(ProjectKind.Static, "qa_demo.db")
            assertEquals(listOf("notes"), tables.tables.map { it.name })

            val preview = repo.readTable(ProjectKind.Static, "qa_demo.db", "notes")
            assertEquals(listOf("id", "body"), preview.columns.map { it.name })
            assertEquals(2, preview.rows.size)
            assertEquals("persisted-one", preview.rows[0][1])
            assertEquals("persisted-two", preview.rows[1][1])

            val persisted = repo.runQuery(
                kind = ProjectKind.Static,
                relativePath = "qa_demo.db",
                rawSql = "SELECT COUNT(*) AS n FROM notes;",
                mode = SqliteAccessMode.ReadOnly,
            )
            assertEquals("2", persisted.rows.single().single())
        } finally {
            disposableRoot.deleteRecursively()
            outsideDir.deleteRecursively()
        }
    }

    @Test
    fun samplePhpProjectSqliteWorkflowAndMarketplaceBridgeWorkEndToEnd() {
        val manager = RuntimePackManager(context)
        val phpInspection = manager.inspect(RuntimePacks.Php)
        assertEquals(
            "Expected installed PHP runtime pack to be Ready, got ${phpInspection.state}: ${phpInspection.message}",
            RuntimePackState.Ready,
            phpInspection.state,
        )
        val sqliteInspection = manager.inspect(RuntimePacks.Sqlite)
        assertEquals(
            "Expected installed SQLite runtime pack to be Ready, got ${sqliteInspection.state}: ${sqliteInspection.message}",
            RuntimePackState.Ready,
            sqliteInspection.state,
        )
        val phpExecutable = requireNotNull(phpInspection.installation?.executable) {
            "Verified PHP executable must be resolved"
        }

        val samplePhpDir = File(context.cacheDir, "qa-sample-php-sqlite-${System.nanoTime()}").apply {
            assertTrue(mkdirs())
        }
        try {
            // Stage the real bundled Linkora PHP Sample project (starter-php)
            listOf("index.php", "styles.css").forEach { assetName ->
                context.assets.open("starter-php/$assetName").use { input ->
                    File(samplePhpDir, assetName).outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
            }

            // Execute starter-php/index.php twice with the real PHP runtime pack so PDO SQLite creates and updates linkora.sqlite
            repeat(2) { runIndex ->
                val process = ProcessBuilder(
                    phpExecutable.absolutePath,
                    File(samplePhpDir, "index.php").absolutePath,
                )
                    .directory(samplePhpDir)
                    .redirectErrorStream(true)
                    .start()
                val output = process.inputStream.bufferedReader().readText()
                assertTrue("PHP sample execution timed out on run ${runIndex + 1}", process.waitFor(15, TimeUnit.SECONDS))
                assertEquals("PHP sample failed on run ${runIndex + 1}: $output", 0, process.exitValue())
                assertTrue("PHP sample output missing heading: $output", output.contains("Your PHP project is running."))
                assertTrue("PHP sample output missing PDO SQLite info: $output", output.contains("PDO SQLite"))
            }
            assertTrue("Expected starter-php/index.php to create linkora.sqlite", File(samplePhpDir, "linkora.sqlite").isFile)

            // Inspect the sample project's real linkora.sqlite via Linkora Core's SqliteRepository + top.linkora.runtime.sqlite
            val repo = SqliteRepository(
                inspectPackProvider = { RuntimePacks.inspectSqlite(context) },
                projectRootProvider = { samplePhpDir },
                projectNameProvider = { "Linkora PHP Sample" },
                tempDirProvider = { File(context.cacheDir, "sqlite-tmp") },
            )
            val dbList = repo.listDatabases(ProjectKind.Php)
            assertEquals(RuntimePackState.Ready, dbList.packInspection.state)
            assertTrue(
                "Expected SqliteRepository to discover linkora.sqlite, found ${dbList.databases.map { it.relativePath }}",
                dbList.databases.any { it.relativePath == "linkora.sqlite" },
            )

            val tables = repo.listTables(ProjectKind.Php, "linkora.sqlite")
            assertTrue(
                "Expected visits table in linkora.sqlite, found ${tables.tables.map { it.name }}",
                tables.tables.any { it.name == "visits" },
            )

            val preview = repo.readTable(ProjectKind.Php, "linkora.sqlite", "visits")
            assertEquals(2, preview.rows.size)
            val countResult = repo.runQuery(
                kind = ProjectKind.Php,
                relativePath = "linkora.sqlite",
                rawSql = "SELECT COUNT(*) AS visit_count FROM visits;",
                mode = SqliteAccessMode.ReadOnly,
            )
            assertEquals("2", countResult.rows.single().single())

            val backup = repo.createVerifiedBackup(ProjectKind.Php, "linkora.sqlite")
            assertTrue("Expected non-empty verified backup", backup.sizeBytes > 0L)

            // Verify MarketplaceRuntimeBridge + bundled catalog-v1.json + DatabaseProviderHub reflect real state honestly
            val packUiState = RuntimePackUiState(
                node = manager.inspect(RuntimePacks.Node),
                php = phpInspection,
                mariaDb = manager.inspect(RuntimePacks.MariaDb),
                sqlite = sqliteInspection,
                connector = manager.inspect(RuntimePacks.Connector),
            )
            val installedItems = MarketplaceRuntimeBridge.installedRuntimePackItems(packUiState)
            val installedSqlite = installedItems.firstOrNull { it.packageName == "top.linkora.runtime.sqlite" }
            assertNotNull("Marketplace installed items must include Ready SQLite pack", installedSqlite)
            assertEquals("SQLite", installedSqlite!!.name)
            assertEquals("Ready", installedSqlite.status)
            assertNull(
                "Python must not appear as a Core code-free RuntimePack item",
                installedItems.firstOrNull { it.packageName == "top.linkora.runtime.python" },
            )

            val catalog = context.assets.open("marketplace/catalog-v1.json").bufferedReader().use {
                MarketplaceCatalogParser.parse(it.readText())
            }
            val sqliteListing = catalog.modules.firstOrNull { it.id == "top.linkora.runtime.sqlite" }
            assertNotNull("SQLite community QA release must be listed", sqliteListing)
            assertTrue("SQLite listing must be published", sqliteListing!!.published)
            assertEquals("3.54.1", sqliteListing.version)
            val pythonListing = catalog.modules.firstOrNull { it.id == "top.linkora.runtime.python" }
            assertNotNull("Python community QA release must be listed", pythonListing)
            assertTrue("Python listing must be published", pythonListing!!.published)
            assertEquals("top.linkora.runtime.python", pythonListing.packageName)
            assertEquals(2, pythonListing.contractVersion)

            val installable = MarketplaceRuntimeBridge.installableIds(
                marketplaceState = MarketplaceUiState.Ready(catalog = catalog, discoveredProviders = emptyList()),
                runtimePackState = packUiState,
            )
            assertTrue(
                "SQLite listing must resolve to the pinned hosted release artifact in QA",
                installable.contains("top.linkora.runtime.sqlite"),
            )
            assertTrue(
                "Independent Python APK must be installable from the catalog",
                installable.contains("top.linkora.runtime.python"),
            )

            val dbHub = DatabaseProviderHub.build(
                sqliteInspection = sqliteInspection,
                mariaDbInspection = packUiState.mariaDb,
                mariaDbRuntimeState = MariaDbRuntimeState(),
                catalog = catalog,
            )
            assertTrue(
                "DatabaseProviderHub must surface installed SQLite in readyProviders",
                dbHub.readyProviders.any { it.id == DatabaseProviderHub.PROVIDER_SQLITE && it.isReady },
            )
        } finally {
            samplePhpDir.deleteRecursively()
        }
    }

    @Test
    fun remotePanelSqliteRoutesEnforceSessionAuthWriteConfirmationAndProjectScoping() {
        val sessionStore = PcControlSessionStore(context)
        val priorEnabled = sessionStore.snapshot().enabled
        val controller = PcControlTransportController(context)
        val workspaceDir = ProjectWorkspaceManager(context).sqliteWorkspaceDirectory(ProjectKind.Static)
        val workspaceExistedBefore = workspaceDir.exists()
        val disposableName = "qa_panel_${System.currentTimeMillis()}.db"
        val priorListener = controller.listener()
        val tlsFp1 = "1".repeat(64)
        val tlsFp2 = "2".repeat(64)
        var activeTlsFingerprint = tlsFp1
        var activeToken: String? = null
        var activeSessionId: String? = null
        var activeSessionExpiresAt = 0L

        fun callPanel(
            path: String,
            body: JSONObject = JSONObject(),
            method: String = "POST",
            token: String? = activeToken,
            tlsFingerprint: String? = activeTlsFingerprint,
            nowMs: Long = System.currentTimeMillis(),
        ): Pair<Int, JSONObject> {
            val envelope = if (tlsFingerprint != null) {
                top.linkora.pccontrol.contract.transport.PanelAuthHeader.encodeRelayEnvelope(
                    tlsFingerprint,
                    token,
                )
            } else {
                ""
            }
            val encoded = PcControlRelay.encodeRequest(
                PcControlRelay.Request(
                    method = method,
                    path = path,
                    limit = null,
                    envelope = envelope,
                    body = if (method == "GET") "" else body.toString(),
                    remoteLabel = "lan-qa",
                    source = null,
                ),
            )
            val rawResponse = controller.handlePanel(encoded, nowMs)
            val (status, responseBody) = PcControlRelay.decodeResponse(rawResponse)
            return status to JSONObject(responseBody)
        }

        try {
            // Establish active TLS listener identity
            controller.handleListenerState(
                PcControlRelay.encodeListenerState(
                    PcControlRelay.ListenerState(
                        state = "listening",
                        address = "192.168.100.70",
                        reason = "",
                        tlsFingerprint = tlsFp1,
                    ),
                ),
            )

            // 1. Disabled Server Management session must deny access (403 panel_disabled)
            sessionStore.setEnabled(false)
            val (disabledStatus, disabledJson) = callPanel(
                PcControlPaths.PANEL_SQLITE_DATABASES,
                JSONObject().put("kind", "static"),
                token = null,
            )
            assertEquals(403, disabledStatus)
            assertEquals("panel_disabled", disabledJson.getString("error"))

            // 1b. Plain HTTP / missing TLS identity is rejected on pairing and every database route (403 panel_tls_required)
            sessionStore.setEnabled(true)
            for (route in listOf(
                PcControlPaths.PANEL_AUTH_STATUS to "GET",
                PcControlPaths.PANEL_AUTH_PAIR to "POST",
                PcControlPaths.PANEL_SQLITE_DATABASES to "POST",
                PcControlPaths.PANEL_SQLITE_QUERY to "POST",
                PcControlPaths.PANEL_SQLITE_IMPORT to "POST",
                PcControlPaths.PANEL_SQLITE_BACKUPS to "POST",
                PcControlPaths.PANEL_DATABASE_IMPORT to "POST",
            )) {
                val (plainStatus, plainJson) = callPanel(
                    path = route.first,
                    body = JSONObject().put("kind", "static").put("code", "AAAA-BBBB"),
                    method = route.second,
                    token = null,
                    tlsFingerprint = null,
                )
                assertEquals("Plain HTTP must be rejected for ${route.first}", 403, plainStatus)
                assertEquals("panel_tls_required", plainJson.getString("error"))
            }

            // 2. Missing and invalid client sessions over TLS must get 401
            for (protectedPath in listOf(
                PcControlPaths.PANEL_SQLITE_DATABASES,
                PcControlPaths.PANEL_SQLITE_QUERY,
                PcControlPaths.PANEL_SQLITE_IMPORT,
                PcControlPaths.PANEL_SQLITE_BACKUPS,
                PcControlPaths.PANEL_DATABASE_IMPORT,
            )) {
                val (missingStatus, missingJson) = callPanel(
                    protectedPath,
                    JSONObject().put("kind", "static"),
                    token = null,
                )
                assertEquals(401, missingStatus)
                assertEquals("panel_auth_required", missingJson.getString("error"))

                val (invalidStatus, invalidJson) = callPanel(
                    protectedPath,
                    JSONObject().put("kind", "static"),
                    token = "lkp_${"Z".repeat(43)}",
                )
                assertEquals(401, invalidStatus)
                assertEquals("panel_session_invalid", invalidJson.getString("error"))
            }

            // 2b. Unauthenticated /api/auth/status over TLS reports tlsRequired + formatted fingerprint
            val (authStatusCode, authStatusJson) = callPanel(
                PcControlPaths.PANEL_AUTH_STATUS,
                method = "GET",
                token = null,
            )
            assertEquals(200, authStatusCode)
            assertFalse(authStatusJson.getBoolean("authenticated"))
            assertTrue(authStatusJson.getBoolean("tlsRequired"))
            assertEquals(
                top.linkora.pccontrol.contract.transport.PcControlTls.formatFingerprint(tlsFp1),
                authStatusJson.getString("tlsFingerprint"),
            )

            // 2c. Concurrent pairing redemption on the real Android store allows EXACTLY one winner
            val pairingWindow = controller.openPairingWindow(allowManagement = true)
            val (badPairStatus, badPairJson) = callPanel(
                PcControlPaths.PANEL_AUTH_PAIR,
                JSONObject().put("code", "AAAA-BBBB").put("clientName", "QA Device Test"),
                token = null,
            )
            assertEquals(403, badPairStatus)
            assertEquals("panel_pairing_invalid", badPairJson.getString("error"))

            val racerCount = 8
            val pool = java.util.concurrent.Executors.newFixedThreadPool(racerCount)
            val ready = java.util.concurrent.CountDownLatch(racerCount)
            val startGate = java.util.concurrent.CountDownLatch(1)
            val raceResults = try {
                val futures = (0 until racerCount).map { idx ->
                    pool.submit<Pair<Int, JSONObject>> {
                        ready.countDown()
                        startGate.await(5, java.util.concurrent.TimeUnit.SECONDS)
                        callPanel(
                            PcControlPaths.PANEL_AUTH_PAIR,
                            JSONObject().put("code", pairingWindow.code).put("clientName", "QA Racer $idx"),
                            token = null,
                        )
                    }
                }
                assertTrue(ready.await(5, java.util.concurrent.TimeUnit.SECONDS))
                startGate.countDown()
                futures.map { it.get(10, java.util.concurrent.TimeUnit.SECONDS) }
            } finally {
                pool.shutdownNow()
            }
            val pairWinners = raceResults.filter { it.first == 200 }
            val pairLosers = raceResults.filter { it.first != 200 }
            assertEquals("Exactly one concurrent caller may redeem the pairing code", 1, pairWinners.size)
            assertEquals(racerCount - 1, pairLosers.size)
            assertTrue(
                pairLosers.all { it.first == 403 && it.second.getString("error") == "panel_pairing_closed" },
            )
            val pairJson = pairWinners.single().second
            assertTrue(pairJson.getBoolean("authenticated"))
            activeToken = pairJson.getString("sessionToken")
            activeSessionId = pairJson.getString("sessionId")
            activeSessionExpiresAt = pairJson.getLong("expiresAtEpochMs")

            // Pairing code is single-use: replaying it must fail (403 panel_pairing_closed)
            val (replayPairStatus, replayPairJson) = callPanel(
                PcControlPaths.PANEL_AUTH_PAIR,
                JSONObject().put("code", pairingWindow.code).put("clientName", "Replay"),
                token = null,
            )
            assertEquals(403, replayPairStatus)
            assertEquals("panel_pairing_closed", replayPairJson.getString("error"))

            // 2d. Authenticated session unlocks pack status + DB listing
            val (listStatus, listJson) = callPanel(
                PcControlPaths.PANEL_SQLITE_DATABASES,
                JSONObject().put("kind", "static"),
            )
            assertEquals(200, listStatus)
            assertTrue(listJson.getJSONObject("pack").getBoolean("ready"))

            // 3. Create requires explicit confirmation
            val (unconfirmedCreateStatus, _) = callPanel(
                PcControlPaths.PANEL_SQLITE_CREATE,
                JSONObject().put("kind", "static").put("name", disposableName),
            )
            assertEquals(403, unconfirmedCreateStatus)

            val (createStatus, createJson) = callPanel(
                PcControlPaths.PANEL_SQLITE_CREATE,
                JSONObject()
                    .put("kind", "static")
                    .put("name", disposableName)
                    .put("confirmCreate", true),
            )
            assertEquals(200, createStatus)
            assertEquals(disposableName, createJson.getString("path"))
            assertFalse(createJson.toString().contains(context.filesDir.absolutePath))

            // 4. Default query is read-only; write rejected without deliberate confirmation
            val (roWriteStatus, _) = callPanel(
                PcControlPaths.PANEL_SQLITE_QUERY,
                JSONObject()
                    .put("kind", "static")
                    .put("database", disposableName)
                    .put("sql", "CREATE TABLE items(id INTEGER PRIMARY KEY, label TEXT);"),
            )
            assertEquals(403, roWriteStatus)

            val (unconfirmedWriteStatus, _) = callPanel(
                PcControlPaths.PANEL_SQLITE_QUERY,
                JSONObject()
                    .put("kind", "static")
                    .put("database", disposableName)
                    .put("sql", "CREATE TABLE items(id INTEGER PRIMARY KEY, label TEXT);")
                    .put("allowWrite", true),
            )
            assertEquals(403, unconfirmedWriteStatus)

            // 5. Confirmed write succeeds and persists
            val (writeStatus, _) = callPanel(
                PcControlPaths.PANEL_SQLITE_QUERY,
                JSONObject()
                    .put("kind", "static")
                    .put("database", disposableName)
                    .put("sql", "BEGIN; CREATE TABLE items(id INTEGER PRIMARY KEY, label TEXT); INSERT INTO items(label) VALUES ('remote-ok'); COMMIT;")
                    .put("allowWrite", true)
                    .put("writeConfirmed", true),
            )
            assertEquals(200, writeStatus)

            // 6. Browse tables and rows through panel
            val (tablesStatus, tablesJson) = callPanel(
                PcControlPaths.PANEL_SQLITE_TABLES,
                JSONObject().put("kind", "static").put("database", disposableName),
            )
            assertEquals(200, tablesStatus)
            assertEquals("items", tablesJson.getJSONArray("tables").getJSONObject(0).getString("name"))

            val (previewStatus, previewJson) = callPanel(
                PcControlPaths.PANEL_SQLITE_TABLE,
                JSONObject()
                    .put("kind", "static")
                    .put("database", disposableName)
                    .put("table", "items"),
            )
            assertEquals(200, previewStatus)
            assertEquals("remote-ok", previewJson.getJSONArray("rows").getJSONArray(0).getString(1))

            // 7. Chunked SQL import requires confirmation and atomically imports .sql dump
            val sqlDump = """
                BEGIN TRANSACTION;
                CREATE TABLE imported_docs(id INTEGER PRIMARY KEY, title TEXT NOT NULL);
                INSERT INTO imported_docs(title) VALUES ('from-sql-dump');
                COMMIT;
            """.trimIndent().toByteArray(Charsets.UTF_8)
            val (unconfirmedImportStatus, _) = callPanel(
                PcControlPaths.PANEL_SQLITE_IMPORT,
                JSONObject()
                    .put("action", "begin")
                    .put("kind", "static")
                    .put("database", disposableName)
                    .put("fileName", "seed.sql")
                    .put("totalBytes", sqlDump.size),
            )
            assertEquals(403, unconfirmedImportStatus)

            val (beginStatus, beginJson) = callPanel(
                PcControlPaths.PANEL_SQLITE_IMPORT,
                JSONObject()
                    .put("action", "begin")
                    .put("kind", "static")
                    .put("database", disposableName)
                    .put("fileName", "seed.sql")
                    .put("totalBytes", sqlDump.size)
                    .put("replace", false)
                    .put("confirmImport", true),
            )
            assertEquals(200, beginStatus)
            val uploadId = beginJson.getString("uploadId")

            val (chunkStatus, _) = callPanel(
                PcControlPaths.PANEL_SQLITE_IMPORT,
                JSONObject()
                    .put("action", "chunk")
                    .put("uploadId", uploadId)
                    .put("offset", 0)
                    .put("encoding", "base64")
                    .put("content", java.util.Base64.getEncoder().encodeToString(sqlDump)),
            )
            assertEquals(200, chunkStatus)

            val (finishStatus, finishJson) = callPanel(
                PcControlPaths.PANEL_SQLITE_IMPORT,
                JSONObject()
                    .put("action", "finish")
                    .put("uploadId", uploadId),
            )
            assertEquals(200, finishStatus)
            assertTrue(finishJson.getBoolean("accepted"))
            assertEquals(2, finishJson.getInt("tableCount"))

            val (importedPreviewStatus, importedPreviewJson) = callPanel(
                PcControlPaths.PANEL_SQLITE_TABLE,
                JSONObject()
                    .put("kind", "static")
                    .put("database", disposableName)
                    .put("table", "imported_docs"),
            )
            assertEquals(200, importedPreviewStatus)
            assertEquals("from-sql-dump", importedPreviewJson.getJSONArray("rows").getJSONArray(0).getString(1))

            // 8. Verified WAL backup + binary .db overwrite + restore via PANEL_SQLITE_BACKUPS
            val repository = SqliteRepository(context)
            val secondName = "qa_panel_src_${System.currentTimeMillis()}.db"
            val createdBackups = mutableListOf<String>()
            try {
                repository.createDatabase(ProjectKind.Static, secondName)
                repository.runQuery(
                    kind = ProjectKind.Static,
                    relativePath = secondName,
                    rawSql = "CREATE TABLE swapped(id INTEGER PRIMARY KEY, tag TEXT); INSERT INTO swapped VALUES (9, 'swapped-bin');",
                    mode = SqliteAccessMode.ReadWrite,
                )
                val stagedBackup = repository.createVerifiedBackup(ProjectKind.Static, secondName)
                createdBackups.add(stagedBackup.name)
                val stagedBytes = top.linkora.mobile.sqlite.SqlitePathGuard
                    .resolveExistingBackup(workspaceDir, stagedBackup.name)
                    .readBytes()

                // Overwrite without overwriteConfirmed must fail fast (403)
                val (deniedOverwriteStatus, _) = callPanel(
                    PcControlPaths.PANEL_SQLITE_IMPORT,
                    JSONObject()
                        .put("action", "begin")
                        .put("kind", "static")
                        .put("database", disposableName)
                        .put("fileName", secondName)
                        .put("totalBytes", stagedBytes.size)
                        .put("format", "sqlite_file")
                        .put("confirmImport", true)
                        .put("overwriteConfirmed", false),
                )
                assertEquals(403, deniedOverwriteStatus)

                // Confirmed overwrite backs up live DB first and imports staged .db
                val (binBeginStatus, binBeginJson) = callPanel(
                    PcControlPaths.PANEL_SQLITE_IMPORT,
                    JSONObject()
                        .put("action", "begin")
                        .put("kind", "static")
                        .put("database", disposableName)
                        .put("fileName", secondName)
                        .put("totalBytes", stagedBytes.size)
                        .put("format", "sqlite_file")
                        .put("confirmImport", true)
                        .put("overwriteConfirmed", true),
                )
                assertEquals(200, binBeginStatus)
                val binUploadId = binBeginJson.getString("uploadId")
                val (binChunkStatus, _) = callPanel(
                    PcControlPaths.PANEL_SQLITE_IMPORT,
                    JSONObject()
                        .put("action", "chunk")
                        .put("uploadId", binUploadId)
                        .put("offset", 0)
                        .put("encoding", "base64")
                        .put("content", java.util.Base64.getEncoder().encodeToString(stagedBytes)),
                )
                assertEquals(200, binChunkStatus)
                val (binFinishStatus, binFinishJson) = callPanel(
                    PcControlPaths.PANEL_SQLITE_IMPORT,
                    JSONObject().put("action", "finish").put("uploadId", binUploadId),
                )
                assertEquals(200, binFinishStatus)
                assertTrue(binFinishJson.getBoolean("overwritten"))
                val verifiedBackupName = binFinishJson.getString("backupName")
                createdBackups.add(verifiedBackupName)

                // Verify swapped table is now active
                val (swappedPreviewStatus, swappedPreviewJson) = callPanel(
                    PcControlPaths.PANEL_SQLITE_TABLE,
                    JSONObject()
                        .put("kind", "static")
                        .put("database", disposableName)
                        .put("table", "swapped"),
                )
                assertEquals(200, swappedPreviewStatus)
                assertEquals("swapped-bin", swappedPreviewJson.getJSONArray("rows").getJSONArray(0).getString(1))

                // Restore verified backup -> original WAL data returns intact
                val (unconfirmedRestoreStatus, _) = callPanel(
                    PcControlPaths.PANEL_SQLITE_BACKUPS,
                    JSONObject()
                        .put("kind", "static")
                        .put("action", "restore")
                        .put("database", disposableName)
                        .put("backupName", verifiedBackupName),
                )
                assertEquals(403, unconfirmedRestoreStatus)

                val (restoreStatus, restoreJson) = callPanel(
                    PcControlPaths.PANEL_SQLITE_BACKUPS,
                    JSONObject()
                        .put("kind", "static")
                        .put("action", "restore")
                        .put("database", disposableName)
                        .put("backupName", verifiedBackupName)
                        .put("confirmRestore", true),
                )
                assertEquals(200, restoreStatus)
                assertTrue(restoreJson.getBoolean("restored"))

                val (restoredPreviewStatus, restoredPreviewJson) = callPanel(
                    PcControlPaths.PANEL_SQLITE_TABLE,
                    JSONObject()
                        .put("kind", "static")
                        .put("database", disposableName)
                        .put("table", "imported_docs"),
                )
                assertEquals(200, restoredPreviewStatus)
                assertEquals("from-sql-dump", restoredPreviewJson.getJSONArray("rows").getJSONArray(0).getString(1))
            } finally {
                listOf("", "-wal", "-shm", "-journal").forEach { suffix ->
                    File(workspaceDir, "$secondName$suffix").delete()
                }
                createdBackups.forEach { backup ->
                    File(File(workspaceDir, ".linkora/sqlite-backups"), backup).delete()
                }
            }

            // 9. MariaDB table replace must be rejected until verified backup/restore exists
            val (mariaReplaceStatus, mariaReplaceJson) = callPanel(
                PcControlPaths.PANEL_DATABASE_IMPORT,
                JSONObject()
                    .put("action", "begin")
                    .put("fileName", "seed.sql")
                    .put("totalBytes", 64)
                    .put("replace", true),
            )
            assertEquals(400, mariaReplaceStatus)
            assertTrue(mariaReplaceJson.getString("message").contains("disabled", ignoreCase = true))

            // 10. Traversal rejected
            val (traversalStatus, traversalJson) = callPanel(
                PcControlPaths.PANEL_SQLITE_TABLES,
                JSONObject().put("kind", "static").put("database", "../escape.db"),
            )
            assertEquals(400, traversalStatus)
            assertEquals("panel_sqlite_path", traversalJson.getString("error"))

            // 11. Expired session rejected on writes, imports, and backup restores (401 panel_session_expired)
            for (protectedPath in listOf(
                PcControlPaths.PANEL_SQLITE_QUERY,
                PcControlPaths.PANEL_SQLITE_IMPORT,
                PcControlPaths.PANEL_SQLITE_BACKUPS,
                PcControlPaths.PANEL_DATABASE_IMPORT,
            )) {
                val (expiredStatus, expiredJson) = callPanel(
                    path = protectedPath,
                    body = JSONObject().put("kind", "static"),
                    nowMs = activeSessionExpiresAt + 1L,
                )
                assertEquals(401, expiredStatus)
                assertEquals("panel_session_expired", expiredJson.getString("error"))
            }

            // 12. Revoked session rejected immediately (401 panel_session_revoked)
            assertTrue(controller.revokePanelSession(requireNotNull(activeSessionId)))
            for (protectedPath in listOf(
                PcControlPaths.PANEL_SQLITE_QUERY,
                PcControlPaths.PANEL_SQLITE_IMPORT,
                PcControlPaths.PANEL_SQLITE_BACKUPS,
                PcControlPaths.PANEL_DATABASE_IMPORT,
            )) {
                val (revokedStatus, revokedJson) = callPanel(
                    path = protectedPath,
                    body = JSONObject().put("kind", "static"),
                )
                assertEquals(401, revokedStatus)
                assertEquals("panel_session_revoked", revokedJson.getString("error"))
            }

            // 13. Transport identity change (new TLS certificate fingerprint) immediately revokes active sessions
            val secondWindow = controller.openPairingWindow(allowManagement = true)
            val (secondPairStatus, secondPairJson) = callPanel(
                PcControlPaths.PANEL_AUTH_PAIR,
                JSONObject().put("code", secondWindow.code).put("clientName", "TLS Rotation Check"),
                token = null,
                tlsFingerprint = tlsFp1,
            )
            assertEquals(200, secondPairStatus)
            val preRotationToken = secondPairJson.getString("sessionToken")
            val (preRotStatus, _) = callPanel(
                PcControlPaths.PANEL_SQLITE_DATABASES,
                JSONObject().put("kind", "static"),
                token = preRotationToken,
                tlsFingerprint = tlsFp1,
            )
            assertEquals(200, preRotStatus)

            // Listener reports a new TLS certificate fingerprint -> all existing sessions must be revoked
            controller.handleListenerState(
                PcControlRelay.encodeListenerState(
                    PcControlRelay.ListenerState(
                        state = "listening",
                        address = "192.168.100.70",
                        reason = "",
                        tlsFingerprint = tlsFp2,
                    ),
                ),
            )
            assertTrue(
                "Active panel sessions must be empty after TLS identity change",
                controller.panelSessions().isEmpty(),
            )
            val (mismatchStatus, mismatchJson) = callPanel(
                PcControlPaths.PANEL_SQLITE_DATABASES,
                JSONObject().put("kind", "static"),
                token = preRotationToken,
                tlsFingerprint = tlsFp1,
            )
            assertEquals(403, mismatchStatus)
            assertEquals("panel_tls_mismatch", mismatchJson.getString("error"))

            val (postRotStatus, postRotJson) = callPanel(
                PcControlPaths.PANEL_SQLITE_DATABASES,
                JSONObject().put("kind", "static"),
                token = preRotationToken,
                tlsFingerprint = tlsFp2,
            )
            assertEquals(401, postRotStatus)
            assertEquals("panel_session_revoked", postRotJson.getString("error"))
        } finally {
            activeSessionId?.let(controller::revokePanelSession)
            controller.closePairingWindow()
            controller.handleListenerState(
                PcControlRelay.encodeListenerState(
                    PcControlRelay.ListenerState(
                        state = priorListener.state,
                        address = priorListener.address,
                        reason = priorListener.reason,
                        tlsFingerprint = priorListener.tlsFingerprint,
                    ),
                ),
            )
            sessionStore.setEnabled(priorEnabled)
            listOf("", "-wal", "-shm", "-journal").forEach { suffix ->
                File(workspaceDir, "$disposableName$suffix").delete()
            }
            if (!workspaceExistedBefore && workspaceDir.isDirectory && workspaceDir.list().isNullOrEmpty()) {
                workspaceDir.delete()
            }
        }
    }

    @Test
    fun panelSecurityModesCoverAllFourCombinationsWarningsPersistenceAndRevocation() {
        val sessionStore = PcControlSessionStore(context)
        val priorEnabled = sessionStore.snapshot().enabled
        val controller = PcControlTransportController(context)
        val priorConfig = controller.panelSecurityConfig()
        val priorListener = controller.listener()
        val tlsFp = "3".repeat(64)

        fun callPanelRaw(
            path: String,
            body: JSONObject = JSONObject(),
            method: String = "POST",
            envelope: String,
        ): Pair<Int, JSONObject> {
            val encoded = PcControlRelay.encodeRequest(
                PcControlRelay.Request(
                    method = method,
                    path = path,
                    limit = null,
                    envelope = envelope,
                    body = if (method == "GET") "" else body.toString(),
                    remoteLabel = "lan-qa",
                    source = null,
                ),
            )
            val (status, resp) = PcControlRelay.decodeResponse(controller.handlePanel(encoded))
            return status to JSONObject(resp)
        }

        try {
            sessionStore.setEnabled(true)
            controller.setRequireBrowserPairing(true)
            controller.setUseHttps(true)
            val policyReply = controller.handleListenerState(
                PcControlRelay.encodeListenerState(
                    PcControlRelay.ListenerState(
                        state = "listening",
                        address = "192.168.100.69",
                        reason = "",
                        tlsFingerprint = tlsFp,
                        transportScheme = "https",
                    ),
                ),
            )
            assertEquals(true, PcControlRelay.decodeTransportPolicy(policyReply)?.useHttps)

            // Combination 1: HTTPS ON + Pairing ON (default)
            val freshStore1 = top.linkora.mobile.pccontrol.PcControlTransportStore(context)
            assertTrue(freshStore1.panelSecurityConfig().requirePairing)
            assertTrue(freshStore1.panelSecurityConfig().useHttps)

            val (httpBlockedStatus, httpBlockedJson) = callPanelRaw(
                PcControlPaths.PANEL_SQLITE_DATABASES,
                JSONObject().put("kind", "static"),
                envelope = top.linkora.pccontrol.contract.transport.PanelAuthHeader.encodeHttpRelayEnvelope(null),
            )
            assertEquals(403, httpBlockedStatus)
            assertEquals("panel_tls_required", httpBlockedJson.getString("error"))

            val (status1, statusJson1) = callPanelRaw(
                PcControlPaths.PANEL_AUTH_STATUS,
                method = "GET",
                envelope = top.linkora.pccontrol.contract.transport.PanelAuthHeader.encodeRelayEnvelope(tlsFp, null),
            )
            assertEquals(200, status1)
            assertTrue(statusJson1.getBoolean("httpsEnabled"))
            assertTrue(statusJson1.getBoolean("pairingRequired"))
            assertFalse(statusJson1.getBoolean("authenticated"))
            assertEquals(0, statusJson1.getJSONArray("warnings").length())
            assertTrue(statusJson1.getString("tlsFingerprint").isNotBlank())

            val win1 = controller.openPairingWindow(allowManagement = true)
            val (pair1Status, pair1Json) = callPanelRaw(
                PcControlPaths.PANEL_AUTH_PAIR,
                JSONObject().put("code", win1.code).put("clientName", "Combo1"),
                envelope = top.linkora.pccontrol.contract.transport.PanelAuthHeader.encodeRelayEnvelope(tlsFp, null),
            )
            assertEquals(200, pair1Status)
            val token1 = pair1Json.getString("sessionToken")

            // Combination 2: HTTPS ON + Pairing OFF
            assertTrue(controller.setRequireBrowserPairing(false))
            assertTrue(controller.panelSessions().isEmpty())
            assertEquals(false, top.linkora.mobile.pccontrol.PcControlTransportStore(context).panelSecurityConfig().requirePairing)

            // Plain HTTP MUST still be rejected when HTTPS is ON
            val (httpStillBlocked, httpStillBlockedJson) = callPanelRaw(
                PcControlPaths.PANEL_SQLITE_DATABASES,
                JSONObject().put("kind", "static"),
                envelope = top.linkora.pccontrol.contract.transport.PanelAuthHeader.encodeHttpRelayEnvelope(null),
            )
            assertEquals(403, httpStillBlocked)
            assertEquals("panel_tls_required", httpStillBlockedJson.getString("error"))

            // Auth status over HTTPS reports pairingRequired=false + LAN access warning + TLS fingerprint
            val (status2, statusJson2) = callPanelRaw(
                PcControlPaths.PANEL_AUTH_STATUS,
                method = "GET",
                envelope = top.linkora.pccontrol.contract.transport.PanelAuthHeader.encodeRelayEnvelope(tlsFp, null),
            )
            assertEquals(200, status2)
            assertTrue(statusJson2.getBoolean("authenticated"))
            assertFalse(statusJson2.getBoolean("pairingRequired"))
            assertTrue(statusJson2.getBoolean("httpsEnabled"))
            assertTrue(statusJson2.getString("tlsFingerprint").isNotBlank())
            assertEquals(1, statusJson2.getJSONArray("warnings").length())
            assertTrue(statusJson2.getJSONArray("warnings").getString(0).contains("same local network", ignoreCase = true))

            // Database and project routes accessible over HTTPS without token, while explicit confirmations & traversal still enforced
            val (dbNoPairStatus, _) = callPanelRaw(
                PcControlPaths.PANEL_SQLITE_DATABASES,
                JSONObject().put("kind", "static"),
                envelope = top.linkora.pccontrol.contract.transport.PanelAuthHeader.encodeRelayEnvelope(tlsFp, null),
            )
            assertEquals(200, dbNoPairStatus)
            val (projNoPairStatus, _) = callPanelRaw(
                PcControlPaths.PANEL_SNAPSHOT,
                method = "GET",
                envelope = top.linkora.pccontrol.contract.transport.PanelAuthHeader.encodeRelayEnvelope(tlsFp, null),
            )
            assertEquals(200, projNoPairStatus)
            val (unconfirmedCreate, _) = callPanelRaw(
                PcControlPaths.PANEL_SQLITE_CREATE,
                JSONObject().put("kind", "static").put("name", "denied_unconfirmed.db"),
                envelope = top.linkora.pccontrol.contract.transport.PanelAuthHeader.encodeRelayEnvelope(tlsFp, null),
            )
            assertEquals(403, unconfirmedCreate)
            val (traversalDenied, _) = callPanelRaw(
                PcControlPaths.PANEL_SQLITE_TABLES,
                JSONObject().put("kind", "static").put("database", "../escape.db"),
                envelope = top.linkora.pccontrol.contract.transport.PanelAuthHeader.encodeRelayEnvelope(tlsFp, null),
            )
            assertEquals(400, traversalDenied)

            // Re-enabling pairing revokes/blocks token1 immediately
            assertTrue(controller.setRequireBrowserPairing(true))
            val (oldTokenAfterToggle, oldTokenJson) = callPanelRaw(
                PcControlPaths.PANEL_SQLITE_DATABASES,
                JSONObject().put("kind", "static"),
                envelope = top.linkora.pccontrol.contract.transport.PanelAuthHeader.encodeRelayEnvelope(tlsFp, token1),
            )
            assertEquals(401, oldTokenAfterToggle)
            assertEquals("panel_session_revoked", oldTokenJson.getString("error"))

            // Combination 3: HTTPS OFF + Pairing ON
            assertTrue(controller.setUseHttps(false))
            val httpPolicyReply = controller.handleListenerState(
                PcControlRelay.encodeListenerState(
                    PcControlRelay.ListenerState(
                        state = "listening",
                        address = "192.168.100.69",
                        reason = "",
                        tlsFingerprint = "",
                        transportScheme = "http",
                    ),
                ),
            )
            assertEquals(false, PcControlRelay.decodeTransportPolicy(httpPolicyReply)?.useHttps)
            assertEquals("", controller.listener().tlsFingerprint)
            assertEquals(false, top.linkora.mobile.pccontrol.PcControlTransportStore(context).panelSecurityConfig().useHttps)

            val (status3, statusJson3) = callPanelRaw(
                PcControlPaths.PANEL_AUTH_STATUS,
                method = "GET",
                envelope = top.linkora.pccontrol.contract.transport.PanelAuthHeader.encodeHttpRelayEnvelope(null),
            )
            assertEquals(200, status3)
            assertFalse(statusJson3.getBoolean("httpsEnabled"))
            assertTrue(statusJson3.getBoolean("pairingRequired"))
            assertEquals("", statusJson3.getString("tlsFingerprint"))
            assertEquals(1, statusJson3.getJSONArray("warnings").length())
            assertTrue(statusJson3.getJSONArray("warnings").getString(0).contains("session tokens", ignoreCase = true))

            // Unauthenticated DB & project routes rejected over HTTP when pairing is ON
            val (httpUnauthDb, _) = callPanelRaw(
                PcControlPaths.PANEL_SQLITE_DATABASES,
                JSONObject().put("kind", "static"),
                envelope = top.linkora.pccontrol.contract.transport.PanelAuthHeader.encodeHttpRelayEnvelope(null),
            )
            assertEquals(401, httpUnauthDb)

            // Pair over explicit HTTP -> succeeds, unlocks routes, and is revoked when HTTPS is re-enabled
            val win3 = controller.openPairingWindow(allowManagement = true)
            val (pair3Status, pair3Json) = callPanelRaw(
                PcControlPaths.PANEL_AUTH_PAIR,
                JSONObject().put("code", win3.code).put("clientName", "HttpPaired"),
                envelope = top.linkora.pccontrol.contract.transport.PanelAuthHeader.encodeHttpRelayEnvelope(null),
            )
            assertEquals(200, pair3Status)
            assertEquals("", pair3Json.getString("tlsFingerprint"))
            val httpToken = pair3Json.getString("sessionToken")

            val (httpAuthedDb, _) = callPanelRaw(
                PcControlPaths.PANEL_SQLITE_DATABASES,
                JSONObject().put("kind", "static"),
                envelope = top.linkora.pccontrol.contract.transport.PanelAuthHeader.encodeHttpRelayEnvelope(httpToken),
            )
            assertEquals(200, httpAuthedDb)

            // Combination 4: HTTPS OFF + Pairing OFF
            assertTrue(controller.setRequireBrowserPairing(false))
            val (status4, statusJson4) = callPanelRaw(
                PcControlPaths.PANEL_AUTH_STATUS,
                method = "GET",
                envelope = top.linkora.pccontrol.contract.transport.PanelAuthHeader.encodeHttpRelayEnvelope(null),
            )
            assertEquals(200, status4)
            assertTrue(statusJson4.getBoolean("authenticated"))
            assertFalse(statusJson4.getBoolean("httpsEnabled"))
            assertFalse(statusJson4.getBoolean("pairingRequired"))
            assertEquals("", statusJson4.getString("tlsFingerprint"))
            assertEquals(2, statusJson4.getJSONArray("warnings").length())

            val (combo4DbStatus, _) = callPanelRaw(
                PcControlPaths.PANEL_SQLITE_DATABASES,
                JSONObject().put("kind", "static"),
                envelope = top.linkora.pccontrol.contract.transport.PanelAuthHeader.encodeHttpRelayEnvelope(null),
            )
            assertEquals(200, combo4DbStatus)

            // Phone-side Server Management switch OFF still denies access even when both HTTP & unpaired are active
            sessionStore.setEnabled(false)
            val (disabledStatus, disabledJson) = callPanelRaw(
                PcControlPaths.PANEL_SQLITE_DATABASES,
                JSONObject().put("kind", "static"),
                envelope = top.linkora.pccontrol.contract.transport.PanelAuthHeader.encodeHttpRelayEnvelope(null),
            )
            assertEquals(403, disabledStatus)
            assertEquals("panel_disabled", disabledJson.getString("error"))

            // Re-enabling HTTPS + pairing immediately rejects plain HTTP AND revokes prior HTTP token
            sessionStore.setEnabled(true)
            controller.setUseHttps(true)
            controller.setRequireBrowserPairing(true)
            val (httpRejectedAgain, _) = callPanelRaw(
                PcControlPaths.PANEL_SQLITE_DATABASES,
                JSONObject().put("kind", "static"),
                envelope = top.linkora.pccontrol.contract.transport.PanelAuthHeader.encodeHttpRelayEnvelope(httpToken),
            )
            assertEquals(403, httpRejectedAgain)
            val (httpTokenOnHttps, httpTokenOnHttpsJson) = callPanelRaw(
                PcControlPaths.PANEL_SQLITE_DATABASES,
                JSONObject().put("kind", "static"),
                envelope = top.linkora.pccontrol.contract.transport.PanelAuthHeader.encodeRelayEnvelope(tlsFp, httpToken),
            )
            assertEquals(401, httpTokenOnHttps)
            assertEquals("panel_session_revoked", httpTokenOnHttpsJson.getString("error"))
        } finally {
            controller.setUseHttps(priorConfig.useHttps)
            controller.setRequireBrowserPairing(priorConfig.requirePairing)
            controller.handleListenerState(
                PcControlRelay.encodeListenerState(
                    PcControlRelay.ListenerState(
                        state = priorListener.state,
                        address = priorListener.address,
                        reason = priorListener.reason,
                        tlsFingerprint = priorListener.tlsFingerprint,
                        transportScheme = priorListener.transportScheme,
                    ),
                ),
            )
            sessionStore.setEnabled(priorEnabled)
        }
    }

    @Test
    fun securityModeToggleOffAndBackOnAcrossRestartNeverRevalidatesOldSessionOrPairingCode() {
        val sessionStore = PcControlSessionStore(context)
        val priorEnabled = sessionStore.snapshot().enabled
        val initialController = PcControlTransportController(context)
        val priorConfig = initialController.panelSecurityConfig()
        val priorListener = initialController.listener()
        val tlsFp = "4".repeat(64)

        fun callOn(
            controller: PcControlTransportController,
            path: String,
            body: JSONObject = JSONObject(),
            envelope: String,
        ): Pair<Int, JSONObject> {
            val encoded = PcControlRelay.encodeRequest(
                PcControlRelay.Request(
                    method = "POST",
                    path = path,
                    limit = null,
                    envelope = envelope,
                    body = body.toString(),
                    remoteLabel = "lan-qa",
                    source = null,
                ),
            )
            val (status, resp) = PcControlRelay.decodeResponse(controller.handlePanel(encoded))
            return status to JSONObject(resp)
        }

        try {
            sessionStore.setEnabled(true)
            initialController.setRequireBrowserPairing(true)
            initialController.setUseHttps(true)
            initialController.handleListenerState(
                PcControlRelay.encodeListenerState(
                    PcControlRelay.ListenerState(
                        state = "listening",
                        address = "192.168.100.69",
                        reason = "",
                        tlsFingerprint = tlsFp,
                        transportScheme = "https",
                    ),
                ),
            )

            // 1. Toggle Require browser pairing OFF -> fresh controller (restart) -> ON
            val winA = initialController.openPairingWindow(allowManagement = true)
            val (pairAStatus, pairAJson) = callOn(
                initialController,
                PcControlPaths.PANEL_AUTH_PAIR,
                JSONObject().put("code", winA.code).put("clientName", "RestartPairing"),
                top.linkora.pccontrol.contract.transport.PanelAuthHeader.encodeRelayEnvelope(tlsFp, null),
            )
            assertEquals(200, pairAStatus)
            val tokenA = pairAJson.getString("sessionToken")
            val staleCodeA = initialController.openPairingWindow(allowManagement = true).code

            assertTrue(initialController.setRequireBrowserPairing(false))
            val restartedA = PcControlTransportController(context)
            assertFalse(restartedA.panelSecurityConfig().requirePairing)
            assertTrue(restartedA.panelSessions().isEmpty())
            assertTrue(restartedA.activePairingWindow() == null)

            assertTrue(restartedA.setRequireBrowserPairing(true))
            val afterReenableA = PcControlTransportController(context)
            val (oldSessionAStatus, oldSessionAJson) = callOn(
                afterReenableA,
                PcControlPaths.PANEL_SQLITE_DATABASES,
                JSONObject().put("kind", "static"),
                top.linkora.pccontrol.contract.transport.PanelAuthHeader.encodeRelayEnvelope(tlsFp, tokenA),
            )
            assertEquals(401, oldSessionAStatus)
            assertEquals("panel_session_revoked", oldSessionAJson.getString("error"))

            val (oldCodeAStatus, oldCodeAJson) = callOn(
                afterReenableA,
                PcControlPaths.PANEL_AUTH_PAIR,
                JSONObject().put("code", staleCodeA).put("clientName", "StaleCode"),
                top.linkora.pccontrol.contract.transport.PanelAuthHeader.encodeRelayEnvelope(tlsFp, null),
            )
            assertEquals(403, oldCodeAStatus)
            assertEquals("panel_pairing_closed", oldCodeAJson.getString("error"))

            // 2. Toggle Use HTTPS OFF -> fresh controller (restart) -> ON (same TLS fingerprint)
            val winB = afterReenableA.openPairingWindow(allowManagement = true)
            val (pairBStatus, pairBJson) = callOn(
                afterReenableA,
                PcControlPaths.PANEL_AUTH_PAIR,
                JSONObject().put("code", winB.code).put("clientName", "RestartHttps"),
                top.linkora.pccontrol.contract.transport.PanelAuthHeader.encodeRelayEnvelope(tlsFp, null),
            )
            assertEquals(200, pairBStatus)
            val tokenB = pairBJson.getString("sessionToken")
            val staleCodeB = afterReenableA.openPairingWindow(allowManagement = true).code

            assertTrue(afterReenableA.setUseHttps(false))
            val restartedB = PcControlTransportController(context)
            assertFalse(restartedB.panelSecurityConfig().useHttps)
            assertEquals("", restartedB.listener().tlsFingerprint)
            assertTrue(restartedB.panelSessions().isEmpty())
            assertTrue(restartedB.activePairingWindow() == null)

            assertTrue(restartedB.setUseHttps(true))
            val afterReenableB = PcControlTransportController(context)
            afterReenableB.handleListenerState(
                PcControlRelay.encodeListenerState(
                    PcControlRelay.ListenerState(
                        state = "listening",
                        address = "192.168.100.69",
                        reason = "",
                        tlsFingerprint = tlsFp,
                        transportScheme = "https",
                    ),
                ),
            )
            val (oldSessionBStatus, oldSessionBJson) = callOn(
                afterReenableB,
                PcControlPaths.PANEL_SQLITE_DATABASES,
                JSONObject().put("kind", "static"),
                top.linkora.pccontrol.contract.transport.PanelAuthHeader.encodeRelayEnvelope(tlsFp, tokenB),
            )
            assertEquals(401, oldSessionBStatus)
            assertEquals("panel_session_revoked", oldSessionBJson.getString("error"))

            val (oldCodeBStatus, oldCodeBJson) = callOn(
                afterReenableB,
                PcControlPaths.PANEL_AUTH_PAIR,
                JSONObject().put("code", staleCodeB).put("clientName", "StaleCodeB"),
                top.linkora.pccontrol.contract.transport.PanelAuthHeader.encodeRelayEnvelope(tlsFp, null),
            )
            assertEquals(403, oldCodeBStatus)
            assertEquals("panel_pairing_closed", oldCodeBJson.getString("error"))
        } finally {
            val cleanup = PcControlTransportController(context)
            cleanup.setUseHttps(priorConfig.useHttps)
            cleanup.setRequireBrowserPairing(priorConfig.requirePairing)
            cleanup.handleListenerState(
                PcControlRelay.encodeListenerState(
                    PcControlRelay.ListenerState(
                        state = priorListener.state,
                        address = priorListener.address,
                        reason = priorListener.reason,
                        tlsFingerprint = priorListener.tlsFingerprint,
                        transportScheme = priorListener.transportScheme,
                    ),
                ),
            )
            sessionStore.setEnabled(priorEnabled)
        }
    }
}
