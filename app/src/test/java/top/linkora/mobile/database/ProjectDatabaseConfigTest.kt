package top.linkora.mobile.database

import java.io.File
import kotlin.io.path.createTempDirectory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import top.linkora.mobile.mariadb.MariaDbRuntimeState
import top.linkora.mobile.marketplace.DiscoveredMarketplaceProvider
import top.linkora.mobile.marketplace.MarketplaceModuleType
import top.linkora.mobile.runtime.RuntimePackInspection
import top.linkora.mobile.runtime.RuntimePackState
import top.linkora.mobile.runtime.RuntimePacks

class ProjectDatabaseConfigTest {
    @Test
    fun autoModeUsesSqliteWhenSqliteIsReadyAndMariaDbIsStopped() {
        val engine = ProjectDatabaseEnvironment.resolveEffectiveEngine(
            selected = ProjectDatabaseEngine.Auto,
            sqliteReady = true,
            mariaDbReady = true,
            mariaDbRunning = false,
        )
        assertEquals(ProjectDatabaseEngine.Sqlite, engine)
    }

    @Test
    fun autoModeUsesMariaDbWhenMariaDbIsRunning() {
        val engine = ProjectDatabaseEnvironment.resolveEffectiveEngine(
            selected = ProjectDatabaseEngine.Auto,
            sqliteReady = true,
            mariaDbReady = true,
            mariaDbRunning = true,
        )
        assertEquals(ProjectDatabaseEngine.MariaDb, engine)
    }

    @Test
    fun explicitSqliteSelectionOverridesRunningMariaDb() {
        val engine = ProjectDatabaseEnvironment.resolveEffectiveEngine(
            selected = ProjectDatabaseEngine.Sqlite,
            sqliteReady = true,
            mariaDbReady = true,
            mariaDbRunning = true,
        )
        assertEquals(ProjectDatabaseEngine.Sqlite, engine)
    }

    @Test
    fun resolveSqliteFileFindsExistingProjectDatabaseOrFallsBackToPreferred() {
        val dir = createTempDirectory("linkora-sqlite-env-test").toFile()
        try {
            val fallback = ProjectDatabaseEnvironment.resolveSqliteFile(dir, "app.db")
            assertEquals(File(dir, "app.db"), fallback)

            val existing = File(dir, "blog.sqlite").apply { writeText("") }
            val discovered = ProjectDatabaseEnvironment.resolveSqliteFile(dir, "app.db")
            assertEquals(existing, discovered)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun databaseHubAutomaticallySurfacesInstalledV2DatabaseRuntimes() {
        val postgres = DiscoveredMarketplaceProvider(
            id = "top.linkora.runtime.postgresql",
            name = "PostgreSQL Runtime",
            packageName = "top.linkora.runtime.postgresql.qa",
            version = "18.7",
            type = MarketplaceModuleType.Runtime,
            capabilities = listOf("database.postgresql", "runtime.status", "runtime.control"),
            openAction = "top.linkora.runtime.postgresql.OPEN",
            summary = "Runs PostgreSQL 18 on loopback",
        )
        val snapshot = DatabaseProviderHub.build(
            sqliteInspection = RuntimePackInspection(
                spec = RuntimePacks.Sqlite,
                state = RuntimePackState.Ready,
                message = "Ready",
            ),
            mariaDbInspection = RuntimePackInspection(
                spec = RuntimePacks.MariaDb,
                state = RuntimePackState.Missing,
                message = "Missing",
            ),
            mariaDbRuntimeState = MariaDbRuntimeState(),
            catalog = null,
            discoveredProviders = listOf(postgres),
            sdk = 31,
            supportedAbis = setOf("arm64-v8a"),
        )

        assertTrue(snapshot.readyProviders.any { it.id == DatabaseProviderHub.PROVIDER_SQLITE })
        val pgCard = snapshot.readyProviders.firstOrNull { it.id == "top.linkora.runtime.postgresql" }
        assertEquals("PostgreSQL", pgCard?.displayName)
        assertEquals(DatabaseModelKind.RelationalServer, pgCard?.model)
        assertEquals("top.linkora.runtime.postgresql.OPEN", pgCard?.openAction)
    }
}
