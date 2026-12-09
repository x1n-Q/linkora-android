package top.linkora.mobile.sqlite

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SqlitePathGuardTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun acceptsValidProjectRelativeDatabasePaths() {
        assertEquals("app.db", SqlitePathGuard.normalizeRelativePath("app.db"))
        assertEquals("data/notes.sqlite", SqlitePathGuard.normalizeRelativePath("data/notes.sqlite"))
        assertEquals("sub/v2/store_1.sqlite3", SqlitePathGuard.normalizeRelativePath("sub/v2/store_1.sqlite3"))
        assertEquals("app.db", SqlitePathGuard.normalizeRelativePath("app", appendDefaultExtension = true))
        assertEquals("data/app.db", SqlitePathGuard.normalizeRelativePath("data/app", appendDefaultExtension = true))
    }

    @Test
    fun rejectsTraversalAbsoluteSidecarHiddenAndNonSqlitePaths() {
        val rejected = listOf(
            "",
            "   ",
            "../outside.db",
            "sub/../../outside.db",
            "/data/data/com.other/app.db",
            "/etc/passwd",
            "file:///data/app.db",
            "C:\\temp\\app.db",
            "sub\\app.db",
            "sub//app.db",
            ".hidden.db",
            ".git/config.db",
            "node_modules/pkg/test.db",
            ".linkora/meta.db",
            "app.db-wal",
            "app.db-shm",
            "app.db-journal",
            "notes.txt",
            "run.sh",
            "a/b/c/d/e/f/g.db",
            "bad\u0000name.db",
        )
        for (candidate in rejected) {
            assertThrowsPathError(candidate) {
                SqlitePathGuard.normalizeRelativePath(candidate, appendDefaultExtension = false)
            }
        }
    }

    @Test
    fun rejectsSymlinkEscapesOnResolveCreateAndList() {
        val projectRoot = tempFolder.newFolder("project")
        val outsideDir = tempFolder.newFolder("outside")
        val outsideDb = File(outsideDir, "secret.db").apply { writeText("outside") }
        val realDb = File(projectRoot, "app.db").apply { writeText("real") }

        val symlinkFile = File(projectRoot, "escape.db")
        Files.createSymbolicLink(symlinkFile.toPath(), outsideDb.toPath())

        val symlinkDir = File(projectRoot, "linked")
        Files.createSymbolicLink(symlinkDir.toPath(), outsideDir.toPath())

        val danglingLink = File(projectRoot, "dangling.db")
        Files.createSymbolicLink(danglingLink.toPath(), File(outsideDir, "new.db").toPath())

        // Valid DB resolves cleanly
        val resolved = SqlitePathGuard.resolveExistingDatabase(projectRoot, "app.db")
        assertEquals("app.db", resolved.relativePath)
        assertEquals(realDb.canonicalFile, resolved.file)

        // Direct symlink escape rejected
        assertThrowsPathError("symlink file") {
            SqlitePathGuard.resolveExistingDatabase(projectRoot, "escape.db")
        }

        // Ancestor symlink escape rejected
        assertThrowsPathError("symlink ancestor") {
            SqlitePathGuard.resolveExistingDatabase(projectRoot, "linked/secret.db")
        }

        // Creation through symlink ancestor or dangling symlink rejected
        assertThrowsPathError("create through symlink dir") {
            SqlitePathGuard.prepareNewDatabase(projectRoot, "linked/created.db")
        }
        assertThrowsPathError("create over dangling symlink") {
            SqlitePathGuard.prepareNewDatabase(projectRoot, "dangling.db")
        }

        // Existing database cannot be overwritten by prepareNewDatabase
        assertThrowsPathError("overwrite existing db") {
            SqlitePathGuard.prepareNewDatabase(projectRoot, "app.db")
        }

        // listDatabases ignores symlinks and sidecars
        File(projectRoot, "app.db-wal").writeText("wal")
        File(projectRoot, "notes.txt").writeText("txt")
        val listed = SqlitePathGuard.listDatabases(projectRoot)
        assertEquals(listOf("app.db"), listed.map(SqliteDatabaseEntry::relativePath))
    }

    @Test
    fun rejectsSymlinkedProjectRoot() {
        val outsideDir = tempFolder.newFolder("outside")
        File(outsideDir, "app.db").writeText("outside")
        val linkedRoot = File(tempFolder.root, "linked-project")
        Files.createSymbolicLink(linkedRoot.toPath(), outsideDir.toPath())

        assertTrue(SqlitePathGuard.listDatabases(linkedRoot).isEmpty())
        assertThrowsPathError("symlinked project root resolve") {
            SqlitePathGuard.resolveExistingDatabase(linkedRoot, "app.db")
        }
        assertThrowsPathError("symlinked project root create") {
            SqlitePathGuard.prepareNewDatabase(linkedRoot, "new.db")
        }
    }

    private fun assertThrowsPathError(label: String, block: () -> Unit) {
        try {
            block()
            fail("Expected SqlitePathException for $label")
        } catch (_: SqlitePathException) {
            // expected
        }
    }
}
