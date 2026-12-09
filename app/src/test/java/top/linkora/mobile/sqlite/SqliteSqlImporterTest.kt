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

