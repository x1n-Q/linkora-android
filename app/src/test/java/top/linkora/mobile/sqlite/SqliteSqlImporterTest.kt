package top.linkora.mobile.sqlite

import java.io.File
import org.junit.Assert.assertEquals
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

class SqliteSqlImporterTest {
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

    private fun readyRepository(sqlite3: File, projectRoot: File): SqliteRepository =
        SqliteRepository(
            inspectPackProvider = {
                RuntimePackInspection(
                    spec = RuntimePacks.Sqlite,
                    state = RuntimePackState.Ready,
                    message = "SQLite ready",
                )
            },
            projectRootProvider = { projectRoot },
            projectNameProvider = { "Test Project" },
            tempDirProvider = { tempFolder.newFolder("tmp-${System.nanoTime()}") },
            executor = SqliteCliExecutor(),
            executableProvider = { sqlite3 },
        )

    @Test
    fun importsDumpWithTransactionsSemicolonsInStringsAndTriggers() {
        val sqlite3 = hostSqlite3()
        assumeNotNull("Host sqlite3 binary not available", sqlite3)

        val projectRoot = tempFolder.newFolder("import-project")
        val repo = readyRepository(sqlite3!!, projectRoot)
        repo.createDatabase(ProjectKind.Node, "app.db")

        val dumpFile = tempFolder.newFile("seed.sql").apply {
            writeText(
                """
                -- Standard sqlite3 .dump style
                PRAGMA foreign_keys=OFF;
                BEGIN TRANSACTION;
                CREATE TABLE notes(id INTEGER PRIMARY KEY, body TEXT NOT NULL);
                CREATE TABLE audit_log(id INTEGER PRIMARY KEY, note_id INTEGER);
                CREATE TRIGGER notes_after_insert AFTER INSERT ON notes
                BEGIN
                    INSERT INTO audit_log(note_id) VALUES (NEW.id);
                END;
                INSERT INTO notes(id, body) VALUES (1, 'hello; world ''quoted''');
                INSERT INTO notes(id, body) VALUES (2, 'second row');
                COMMIT;
                """.trimIndent(),
            )
        }

        val result = repo.importSqlFile(
            kind = ProjectKind.Node,
            relativePath = "app.db",
            sourceFile = dumpFile,
            fileName = "seed.sql",
            replace = false,
        )
        assertEquals("app.db", result.databasePath)
        assertEquals(5, result.statements)
        assertEquals(3, result.skippedStatements)
        assertEquals(2, result.tableCount)

        val notes = repo.readTable(ProjectKind.Node, "app.db", "notes")
        assertEquals(2, notes.rows.size)
        assertEquals("hello; world 'quoted'", notes.rows[0][1])

        // Trigger fired during import and populated audit_log
        val audits = repo.readTable(ProjectKind.Node, "app.db", "audit_log")
        assertEquals(2, audits.rows.size)
    }

    @Test
    fun replaceModeDropsPriorObjectsAndRollsBackAtomicallyOnError() {
        val sqlite3 = hostSqlite3()
        assumeNotNull("Host sqlite3 binary not available", sqlite3)

        val projectRoot = tempFolder.newFolder("replace-project")
        val repo = readyRepository(sqlite3!!, projectRoot)
        repo.createDatabase(ProjectKind.Php, "store.db")
        repo.runQuery(
            kind = ProjectKind.Php,
            relativePath = "store.db",
            rawSql = "CREATE TABLE legacy(id INTEGER PRIMARY KEY, v TEXT); INSERT INTO legacy VALUES (1, 'keep');",
            mode = SqliteAccessMode.ReadWrite,
        )

        // Broken dump with replace=true must roll back atomically and preserve legacy table!
        val brokenDump = tempFolder.newFile("broken.sql").apply {
            writeText(
                """
                CREATE TABLE fresh(id INTEGER PRIMARY KEY);
                INSERT INTO non_existent_table VALUES (1);
                """.trimIndent(),
            )
        }
        try {
            repo.importSqlFile(
                kind = ProjectKind.Php,
                relativePath = "store.db",
                sourceFile = brokenDump,
                fileName = "broken.sql",
                replace = true,
            )
            fail("Expected SqliteQueryException for broken SQL dump")
        } catch (_: SqliteQueryException) {
            // expected
        }
        val preserved = repo.readTable(ProjectKind.Php, "store.db", "legacy")
        assertEquals(listOf(listOf("1", "keep")), preserved.rows)

        // Valid dump with replace=true drops legacy and creates replacement cleanly
        val validDump = tempFolder.newFile("valid.sql").apply {
            writeText("CREATE TABLE fresh(id INTEGER PRIMARY KEY, name TEXT); INSERT INTO fresh VALUES (1, 'new');")
        }
        val replaced = repo.importSqlFile(
            kind = ProjectKind.Php,
            relativePath = "store.db",
            sourceFile = validDump,
            fileName = "valid.sql",
            replace = true,
        )
        assertEquals(1, replaced.tableCount)
        assertEquals(listOf("fresh"), repo.listTables(ProjectKind.Php, "store.db").tables.map { it.name })
    }

    @Test
    fun rejectsUnsafeStatementsDotCommandsAndInvalidFilenames() {
        val unsafePayloads = listOf(
            ".shell id",
            "ATTACH DATABASE '/tmp/other.db' AS other;",
            "DETACH DATABASE other;",
            "SELECT load_extension('/tmp/evil.so');",
            "VACUUM INTO '/tmp/exfil.db';",
            "PRAGMA writable_schema = ON;",
            "CREATE TABLE t(a TEXT); INSERT INTO t VALUES ('bad\u0000byte');",
        )
        for (sql in unsafePayloads) {
            try {
                SqliteSqlImporter.prepareSanitizedScript(
                    input = sql.reader(),
                    output = java.io.StringWriter(),
                    dropStatements = emptyList(),
                )
                fail("Expected SqlitePolicyException for unsafe import: $sql")
            } catch (_: SqlitePolicyException) {
                // expected
            }
        }

        try {
            SqliteSqlImporter.validateFileName("notes.txt")
            fail("Expected SqlitePathException for non-.sql extension")
        } catch (_: SqlitePathException) {
            // expected
        }
        assertTrue(SqliteSqlImporter.validateFileName("backup_2026.sql") == "backup_2026.sql")
    }

    @Test
    fun binaryDatabaseImportCreatesVerifiedWalBackupAndRestoresCleanly() {
        val sqlite3 = hostSqlite3()
        assumeNotNull("Host sqlite3 binary not available", sqlite3)

        val projectRoot = tempFolder.newFolder("wal-backup-project")
        val stagingRoot = tempFolder.newFolder("wal-staging-project")
        val repo = readyRepository(sqlite3!!, projectRoot)
        val stagingRepo = readyRepository(sqlite3, stagingRoot)

        // Create live DB in WAL mode with original data
        repo.createDatabase(ProjectKind.Static, "live.db")
        repo.runQuery(
            kind = ProjectKind.Static,
            relativePath = "live.db",
            rawSql = "PRAGMA journal_mode = WAL; CREATE TABLE items(id INTEGER PRIMARY KEY, label TEXT); INSERT INTO items VALUES (1, 'orig-wal-1'), (2, 'orig-wal-2');",
            mode = SqliteAccessMode.ReadWrite,
        )

        // Create a separate valid SQLite database to import
        stagingRepo.createDatabase(ProjectKind.Static, "incoming.db")
        stagingRepo.runQuery(
            kind = ProjectKind.Static,
            relativePath = "incoming.db",
            rawSql = "CREATE TABLE replaced_items(id INTEGER PRIMARY KEY, title TEXT); INSERT INTO replaced_items VALUES (10, 'imported-bin');",
            mode = SqliteAccessMode.ReadWrite,
        )
        // Snapshot staging DB cleanly so all WAL pages are included in incomingFile
        val incomingBackup = stagingRepo.createVerifiedBackup(ProjectKind.Static, "incoming.db")
        val incomingFile = SqlitePathGuard.resolveExistingBackup(stagingRoot, incomingBackup.name)

        // 1. Overwrite without confirmation must be rejected and preserve original DB
        try {
            repo.importDatabaseFile(
                kind = ProjectKind.Static,
                destinationRelativePath = "live.db",
                stagedFile = incomingFile,
                fileName = "incoming.db",
                overwriteConfirmed = false,
            )
            fail("Expected SqlitePolicyException when overwriteConfirmed=false")
        } catch (_: SqlitePolicyException) {
            // expected
        }
        assertEquals(2, repo.readTable(ProjectKind.Static, "live.db", "items").rows.size)

        // 2. Corrupt/non-SQLite binary file must be rejected without modifying live DB
        val fakeDb = tempFolder.newFile("fake.db").apply { writeText("not a sqlite database file") }
        try {
            repo.importDatabaseFile(
                kind = ProjectKind.Static,
                destinationRelativePath = "live.db",
                stagedFile = fakeDb,
                fileName = "fake.db",
                overwriteConfirmed = true,
            )
            fail("Expected SqliteQueryException for invalid SQLite header")
        } catch (_: SqliteQueryException) {
            // expected
        }
        assertEquals(2, repo.readTable(ProjectKind.Static, "live.db", "items").rows.size)

        // 3. Confirmed overwrite creates a verified backup and imports incoming.db cleanly
        val imported = repo.importDatabaseFile(
            kind = ProjectKind.Static,
            destinationRelativePath = "live.db",
            stagedFile = incomingFile,
            fileName = "incoming.db",
            overwriteConfirmed = true,
        )
        assertTrue(imported.overwritten)
        val backupName = requireNotNull(imported.backupName)
        assertEquals(listOf("replaced_items"), repo.listTables(ProjectKind.Static, "live.db").tables.map { it.name })
        assertEquals(
            listOf(listOf("10", "imported-bin")),
            repo.readTable(ProjectKind.Static, "live.db", "replaced_items").rows,
        )

        // 4. Restoring the verified backup brings back ALL original WAL data intact!
        repo.restoreVerifiedBackup(
            kind = ProjectKind.Static,
            relativePath = "live.db",
            backupName = backupName,
        )
        assertEquals(listOf("items"), repo.listTables(ProjectKind.Static, "live.db").tables.map { it.name })
        assertEquals(
            listOf(listOf("1", "orig-wal-1"), listOf("2", "orig-wal-2")),
            repo.readTable(ProjectKind.Static, "live.db", "items").rows,
        )
    }

    @Test
    fun importDatabaseFileRollsBackAndVerifiesOriginalDatabaseWhenOverwriteFails() {
        val sqlite3 = hostSqlite3()
        assumeNotNull("Host sqlite3 binary not available", sqlite3)

        val projectRoot = tempFolder.newFolder("recover-ok-project")
        val stagingRoot = tempFolder.newFolder("recover-ok-staging")
        val setupRepo = readyRepository(sqlite3!!, projectRoot)
        val stagingRepo = readyRepository(sqlite3, stagingRoot)

        setupRepo.createDatabase(ProjectKind.Static, "live.db")
        setupRepo.runQuery(
            kind = ProjectKind.Static,
            relativePath = "live.db",
            rawSql = "PRAGMA journal_mode = WAL; CREATE TABLE keep_me(id INTEGER PRIMARY KEY, label TEXT); INSERT INTO keep_me VALUES (1, 'original-row');",
            mode = SqliteAccessMode.ReadWrite,
        )
        stagingRepo.createDatabase(ProjectKind.Static, "bad_stage.db")
        stagingRepo.runQuery(
            kind = ProjectKind.Static,
            relativePath = "bad_stage.db",
            rawSql = "CREATE TABLE overwritten_partial(id INTEGER PRIMARY KEY);",
            mode = SqliteAccessMode.ReadWrite,
        )
        val stagedBackup = stagingRepo.createVerifiedBackup(ProjectKind.Static, "bad_stage.db")
        val stagedFile = SqlitePathGuard.resolveExistingBackup(stagingRoot, stagedBackup.name)

        // Simulate an overwrite that actually mutates target DB and then fails post-overwrite integrity check.
        // Rollback must invoke real SQLite .restore from backup AND pass real PRAGMA integrity_check.
        var postOverwriteCheckFailed = false
        val faultExecutor = object : SqliteCliExecutor() {
            override fun checkIntegrity(
                executable: File,
                databaseFile: File,
                tempDirectory: File,
                limits: SqliteExecutionLimits,
            ) {
                if (!postOverwriteCheckFailed && databaseFile.name == "live.db") {
                    postOverwriteCheckFailed = true
                    throw SqliteQueryException("Simulated post-overwrite integrity check failure")
                }
                super.checkIntegrity(executable, databaseFile, tempDirectory, limits)
            }
        }
        val faultRepo = SqliteRepository(
            inspectPackProvider = {
                RuntimePackInspection(
                    spec = RuntimePacks.Sqlite,
                    state = RuntimePackState.Ready,
                    message = "SQLite ready",
                )
            },
            projectRootProvider = { projectRoot },
            projectNameProvider = { "Recovery Project" },
            tempDirProvider = { tempFolder.newFolder("tmp-${System.nanoTime()}") },
            executor = faultExecutor,
            executableProvider = { sqlite3 },
        )

        try {
            faultRepo.importDatabaseFile(
                kind = ProjectKind.Static,
                destinationRelativePath = "live.db",
                stagedFile = stagedFile,
                fileName = "bad_stage.db",
                overwriteConfirmed = true,
            )
            fail("Expected SqliteImportRecoveryException after overwrite failure")
        } catch (error: SqliteImportRecoveryException) {
            assertTrue(error.recoveredAndVerified)
            assertEquals(null, error.recoveryError)
            assertTrue(error.importError.message.orEmpty().contains("Simulated post-overwrite integrity check failure"))
            assertTrue(error.message.orEmpty().contains("Restored and verified"))
            assertTrue(error.message.orEmpty().contains(error.backupName))
        }

        // Original WAL table and row are actually restored and verified!
        assertEquals(listOf("keep_me"), setupRepo.listTables(ProjectKind.Static, "live.db").tables.map { it.name })
        assertEquals(
            listOf(listOf("1", "original-row")),
            setupRepo.readTable(ProjectKind.Static, "live.db", "keep_me").rows,
        )
    }

    @Test
    fun importDatabaseFilePreservesBothImportAndRecoveryErrorsWhenRestoreFails() {
        val sqlite3 = hostSqlite3()
        assumeNotNull("Host sqlite3 binary not available", sqlite3)

        val projectRoot = tempFolder.newFolder("recover-fail-project")
        val stagingRoot = tempFolder.newFolder("recover-fail-staging")
        val setupRepo = readyRepository(sqlite3!!, projectRoot)
        val stagingRepo = readyRepository(sqlite3, stagingRoot)

        setupRepo.createDatabase(ProjectKind.Static, "live.db")
        setupRepo.runQuery(
            kind = ProjectKind.Static,
            relativePath = "live.db",
            rawSql = "CREATE TABLE keep_me(id INTEGER PRIMARY KEY);",
            mode = SqliteAccessMode.ReadWrite,
        )
        stagingRepo.createDatabase(ProjectKind.Static, "incoming.db")
        val stagedBackup = stagingRepo.createVerifiedBackup(ProjectKind.Static, "incoming.db")
        val stagedFile = SqlitePathGuard.resolveExistingBackup(stagingRoot, stagedBackup.name)

        // Force BOTH the overwrite .restore AND the rollback .restore to fail.
        var restoreCalls = 0
        val doubleFaultExecutor = object : SqliteCliExecutor() {
            override fun restoreDatabase(
                executable: File,
                targetDatabase: File,
                sourceBackupOrStaged: File,
                tempDirectory: File,
                timeoutMs: Long,
                busyTimeoutMs: Int,
            ): Long {
                restoreCalls += 1
                if (restoreCalls == 1) {
                    throw SqliteQueryException("Simulated overwrite disk-full failure")
                }
                throw SqliteQueryException("Simulated rollback restore I/O error")
            }
        }
        val faultRepo = SqliteRepository(
            inspectPackProvider = {
                RuntimePackInspection(
                    spec = RuntimePacks.Sqlite,
                    state = RuntimePackState.Ready,
                    message = "SQLite ready",
                )
            },
            projectRootProvider = { projectRoot },
            projectNameProvider = { "Double Fault Project" },
            tempDirProvider = { tempFolder.newFolder("tmp-${System.nanoTime()}") },
            executor = doubleFaultExecutor,
            executableProvider = { sqlite3 },
        )

        try {
            faultRepo.importDatabaseFile(
                kind = ProjectKind.Static,
                destinationRelativePath = "live.db",
                stagedFile = stagedFile,
                fileName = "incoming.db",
                overwriteConfirmed = true,
            )
            fail("Expected SqliteImportRecoveryException when overwrite and rollback both fail")
        } catch (error: SqliteImportRecoveryException) {
            assertEquals(2, restoreCalls)
            assertTrue(!error.recoveredAndVerified)
            assertTrue(error.importError.message.orEmpty().contains("Simulated overwrite disk-full failure"))
            assertTrue(error.recoveryError?.message.orEmpty().contains("Simulated rollback restore I/O error"))
            assertTrue(error.suppressedExceptions.contains(error.recoveryError))
            val msg = error.message.orEmpty()
            assertTrue("Message must include import error", msg.contains("Simulated overwrite disk-full failure"))
            assertTrue("Message must include recovery error", msg.contains("Simulated rollback restore I/O error"))
            assertTrue("Message must include backup name", msg.contains(error.backupName))
            assertTrue("Message must warn not to assume DB is intact", msg.contains("do not assume", ignoreCase = true))
            assertTrue("Message must not falsely claim DB was restored/verified", !msg.contains("Restored and verified"))
        }
    }
}
