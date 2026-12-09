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

