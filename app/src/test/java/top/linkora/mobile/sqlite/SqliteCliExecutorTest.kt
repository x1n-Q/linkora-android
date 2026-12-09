package top.linkora.mobile.sqlite

import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import top.linkora.mobile.project.ProjectKind
import top.linkora.mobile.runtime.RuntimePackInspection
import top.linkora.mobile.runtime.RuntimePackState
import top.linkora.mobile.runtime.RuntimePacks

class SqliteCliExecutorTest {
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

    private fun readyRepository(
        sqliteBinary: File,
        projectRoot: File,
        executor: SqliteCliExecutor = SqliteCliExecutor(),
    ): SqliteRepository = SqliteRepository(
        inspectPackProvider = {
            RuntimePackInspection(
                spec = RuntimePacks.Sqlite,
                state = RuntimePackState.Ready,
                message = "SQLite ${RuntimePacks.Sqlite.runtimeVersion} is ready.",
            )
        },
        projectRootProvider = { projectRoot },
        projectNameProvider = { kind -> "Test ${kind.id}" },
        tempDirProvider = { tempFolder.newFolder("tmp-${System.nanoTime()}") },
        executor = executor,
        executableProvider = { sqliteBinary },
    )

    @Test
    fun repositorySupportsCreateCrudTransactionsPersistenceAndEmptyTablePreview() {
        val sqlite3 = hostSqlite3()
        assumeNotNull("Host sqlite3 binary not available", sqlite3)

        val projectRoot = tempFolder.newFolder("project")
        val repo = readyRepository(sqlite3!!, projectRoot)

        val created = repo.createDatabase(ProjectKind.Node, "notes")
        assertEquals("notes.db", created.relativePath)
        assertTrue(created.sizeBytes >= 4_096L)

        // Create table + commit transaction
        val writeRes = repo.runQuery(
            kind = ProjectKind.Node,
            relativePath = "notes.db",
            rawSql = """
                BEGIN;
                CREATE TABLE items(id INTEGER PRIMARY KEY, title TEXT NOT NULL, extra TEXT);
                CREATE TABLE empty_tbl(id INTEGER PRIMARY KEY, label TEXT);
                INSERT INTO items(title, extra) VALUES ('alpha', NULL), ('beta', 'ok');
                COMMIT;
            """.trimIndent(),
            mode = SqliteAccessMode.ReadWrite,
        )
        assertFalse(writeRes.readOnly)

        // Verify rollback leaves state unchanged
        repo.runQuery(
            kind = ProjectKind.Node,
            relativePath = "notes.db",
            rawSql = "BEGIN; INSERT INTO items(title) VALUES ('rolled_back'); ROLLBACK;",
            mode = SqliteAccessMode.ReadWrite,
        )

        // List tables
        val tables = repo.listTables(ProjectKind.Node, "notes.db")
        assertEquals(listOf("empty_tbl", "items"), tables.tables.map(SqliteTableInfo::name))

        // Preview populated table (read-only)
        val preview = repo.readTable(ProjectKind.Node, "notes.db", "items")
        assertEquals(listOf("id", "title", "extra"), preview.columns.map(SqliteColumnInfo::name))
        assertEquals(2, preview.rows.size)
        assertEquals("alpha", preview.rows[0][1])
        assertNull(preview.rows[0][2])
        assertEquals("beta", preview.rows[1][1])

        // Preview empty table preserves column headers from PRAGMA table_info
        val emptyPreview = repo.readTable(ProjectKind.Node, "notes.db", "empty_tbl")
        assertEquals(listOf("id", "label"), emptyPreview.columns.map(SqliteColumnInfo::name))
        assertTrue(emptyPreview.rows.isEmpty())

        // Read-only query returns persisted rows across a fresh process invocation
        val readRes = repo.runQuery(
            kind = ProjectKind.Node,
            relativePath = "notes.db",
            rawSql = "SELECT title FROM items ORDER BY id;",
            mode = SqliteAccessMode.ReadOnly,
        )
        assertTrue(readRes.readOnly)
        assertEquals(listOf("title"), readRes.columns)
        assertEquals(listOf(listOf("alpha"), listOf("beta")), readRes.rows)
    }

