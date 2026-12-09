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

    @Test
    fun executorEnforcesReadonlyAtVfsLevelEvenIfPolicyBypassed() {
        val sqlite3 = hostSqlite3()
        assumeNotNull("Host sqlite3 binary not available", sqlite3)

        val projectRoot = tempFolder.newFolder("ro-project")
        val repo = readyRepository(sqlite3!!, projectRoot)
        repo.createDatabase(ProjectKind.Static, "ro.db")
        val dbFile = File(projectRoot, "ro.db")

        val executor = SqliteCliExecutor()
        try {
            executor.execute(
                executable = sqlite3,
                databaseFile = dbFile,
                sql = "CREATE TABLE should_fail(id INTEGER);",
                mode = SqliteAccessMode.ReadOnly,
                tempDirectory = tempFolder.newFolder("ro-tmp"),
            )
            fail("Expected SqlitePolicyException from sqlite3 -readonly")
        } catch (_: SqlitePolicyException) {
            // expected
        }
    }

    @Test
    fun executorMapsLockedDatabaseToSqliteBusyException() {
        val sqlite3 = hostSqlite3()
        assumeNotNull("Host sqlite3 binary not available", sqlite3)

        val projectRoot = tempFolder.newFolder("lock-project")
        val repo = readyRepository(sqlite3!!, projectRoot)
        repo.createDatabase(ProjectKind.Static, "locked.db")
        val dbFile = File(projectRoot, "locked.db")
        repo.runQuery(
            kind = ProjectKind.Static,
            relativePath = "locked.db",
            rawSql = "PRAGMA journal_mode = DELETE; CREATE TABLE t(x INTEGER);",
            mode = SqliteAccessMode.ReadWrite,
        )

        val locker = ProcessBuilder(sqlite3.absolutePath, dbFile.absolutePath).start()
        try {
            val writer = locker.outputStream.bufferedWriter(Charsets.UTF_8)
            writer.write("BEGIN EXCLUSIVE; INSERT INTO t VALUES (1); SELECT 'LOCKED';\n")
            writer.flush()
            val line = locker.inputStream.bufferedReader(Charsets.UTF_8).readLine()
            assertEquals("LOCKED", line?.trim())

            val shortLimits = SqliteExecutionLimits.REMOTE.copy(
                busyTimeoutMs = 100,
                timeoutMs = 2_000L,
            )
            try {
                repo.runQuery(
                    kind = ProjectKind.Static,
                    relativePath = "locked.db",
                    rawSql = "INSERT INTO t VALUES (2);",
                    mode = SqliteAccessMode.ReadWrite,
                    limits = shortLimits,
                )
                fail("Expected SqliteBusyException while exclusive lock is held")
            } catch (_: SqliteBusyException) {
                // expected
            }
        } finally {
            locker.destroyForcibly()
            locker.waitFor(2, TimeUnit.SECONDS)
        }
    }

    @Test
    fun executorEnforcesConcurrencyTimeoutAndCancellationBounds() {
        val sleeperScript = tempFolder.newFile("fake-sqlite.sh").apply {
            writeText(
                """
                #!/usr/bin/env bash
                sleep 5
                """.trimIndent(),
            )
            setExecutable(true)
        }
        val dummyDb = tempFolder.newFile("dummy.db")
        val tmpDir = tempFolder.newFolder("exec-tmp")

        // 1. Timeout kills subprocess cleanly
        val timeoutExecutor = SqliteCliExecutor(maxConcurrentJobs = 2)
        try {
            timeoutExecutor.execute(
                executable = sleeperScript,
                databaseFile = dummyDb,
                sql = "SELECT 1;",
                mode = SqliteAccessMode.ReadOnly,
                tempDirectory = tmpDir,
                limits = SqliteExecutionLimits.REMOTE.copy(timeoutMs = 200L),
            )
            fail("Expected SqliteTimeoutException")
        } catch (_: SqliteTimeoutException) {
            // expected
        }

        // 2. Concurrency limit rejects excess concurrent jobs
        val limitedExecutor = SqliteCliExecutor(maxConcurrentJobs = 1, acquireWaitMs = 100L)
        val started = CountDownLatch(1)
        val firstError = AtomicReference<Throwable?>()
        val worker = Thread {
            try {
                started.countDown()
                limitedExecutor.execute(
                    executable = sleeperScript,
                    databaseFile = dummyDb,
                    sql = "SELECT 1;",
                    mode = SqliteAccessMode.ReadOnly,
                    tempDirectory = tmpDir,
                    limits = SqliteExecutionLimits.LOCAL.copy(timeoutMs = 3_000L),
                )
            } catch (error: Throwable) {
                firstError.set(error)
            }
        }
        worker.start()
        assertTrue(started.await(1, TimeUnit.SECONDS))
        Thread.sleep(150)

        try {
            limitedExecutor.execute(
                executable = sleeperScript,
                databaseFile = dummyDb,
                sql = "SELECT 1;",
                mode = SqliteAccessMode.ReadOnly,
                tempDirectory = tmpDir,
                limits = SqliteExecutionLimits.LOCAL.copy(timeoutMs = 1_000L),
            )
            fail("Expected SqliteBusyException when concurrency limit is saturated")
        } catch (_: SqliteBusyException) {
            // expected
        }

        // 3. Interrupting the running thread cancels cleanly
        worker.interrupt()
        worker.join(2_000)
        assertFalse("Cancelled worker thread should terminate promptly", worker.isAlive)
        assertTrue(firstError.get() is InterruptedException)
    }

    @Test
    fun parsesMultipleJsonResultSetsAndBoundsRowsColumnsAndCells() {
        val stdout = """
            [{"ignored":1}]
            [{"a":1,"b":"${"x".repeat(300)}","c":null},{"a":2,"b":"ok","c":"z"},{"a":3,"b":"extra","c":"w"}]
        """.trimIndent()
        val parsed = SqliteCliExecutor.parseJsonResultSets(
            stdout = stdout,
            limits = SqliteExecutionLimits.REMOTE.copy(
                maxRows = 2,
                maxColumns = 2,
                maxCellChars = 10,
            ),
            durationMs = 7L,
        )
        assertEquals(listOf("a", "b"), parsed.columns)
        assertEquals(2, parsed.rows.size)
        assertEquals("xxxxxxxxxx...", parsed.rows[0][1])
        assertTrue(parsed.truncated)
        assertEquals(7L, parsed.durationMs)
    }
}
