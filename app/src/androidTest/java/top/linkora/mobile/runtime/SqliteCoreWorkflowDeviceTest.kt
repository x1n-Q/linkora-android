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

