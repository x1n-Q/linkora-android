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

