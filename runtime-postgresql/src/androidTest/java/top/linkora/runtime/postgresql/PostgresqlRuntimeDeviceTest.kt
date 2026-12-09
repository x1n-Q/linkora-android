package top.linkora.runtime.postgresql

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import top.linkora.module.contract.ILinkoraRuntime
import top.linkora.module.contract.LinkoraModuleWire
import top.linkora.module.contract.LinkoraPlatformContract
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class PostgresqlRuntimeDeviceTest {
    @Test
    fun runtimeInitializesAuthenticatesPersistsAndStops() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val startIntent = Intent(context, PostgresqlRuntimeService::class.java)
            .setAction(PostgresqlRuntimeService.ACTION_START)
        context.startForegroundService(startIntent)
        val connection = RuntimeConnection()
        val bindIntent = Intent(LinkoraPlatformContract.RUNTIME_DISCOVERY_ACTION)
            .setPackage(context.packageName)
        assertTrue(context.bindService(bindIntent, connection, Context.BIND_AUTO_CREATE))
        assertTrue("Binder service did not connect", connection.connected.await(20, TimeUnit.SECONDS))
        val runtime = requireNotNull(connection.runtime)

        try {
            assertEquals(LinkoraPlatformContract.PROTOCOL_VERSION, runtime.protocolVersion())
            val descriptor = LinkoraModuleWire.decodeDescriptor(runtime.descriptor())
            assertEquals("top.linkora.runtime.postgresql", descriptor.id)
            assertTrue(descriptor.capabilities.contains("database.postgresql"))

            val started = LinkoraModuleWire.decode(
                runtime.execute(LinkoraModuleWire.encode(mapOf("action" to "start", "port" to "55439"))),
            )
            assertEquals("running", started["status"])
            assertEquals("127.0.0.1", started["host"])
            assertEquals("55439", started["port"])

            val credentials = LinkoraModuleWire.decode(
                runtime.execute(LinkoraModuleWire.encode(mapOf("action" to "credentials"))),
            )
            assertEquals("linkora", credentials["username"])
            assertEquals("postgres", credentials["database"])
            assertTrue((credentials["password"]?.length ?: 0) >= 16)

            val table = "linkora_qa_${UUID.randomUUID().toString().replace("-", "")}" 
            val transaction = LinkoraModuleWire.decode(
                runtime.execute(
                    LinkoraModuleWire.encode(
                        mapOf(
                            "action" to "sql",
                            "query" to "CREATE TABLE $table (value text); " +
                                "INSERT INTO $table VALUES ('committed'); BEGIN; " +
                                "UPDATE $table SET value='rolled-back'; ROLLBACK; SELECT value FROM $table",
                        ),
                    ),
                ),
            )
            assertEquals("ok", transaction["status"])
            assertTrue(transaction["output"].orEmpty().contains("committed"))
            assertFalse(transaction["output"].orEmpty().contains("rolled-back"))

            val psql = java.io.File(context.applicationInfo.nativeLibraryDir, "libpsql.so")
            val badAuth = ProcessBuilder(
                psql.absolutePath, "-X", "-w", "-h", "127.0.0.1", "-p", "55439",
                "-U", "linkora", "-d", "postgres", "-c", "SELECT 1",
            ).redirectErrorStream(true).apply {
                environment()["PGPASSWORD"] = "definitely-not-the-password"
            }.start()
            assertTrue("Bad-password probe timed out", badAuth.waitFor(15, TimeUnit.SECONDS))
            assertFalse("A bad PostgreSQL password was accepted", badAuth.exitValue() == 0)

            val stopped = LinkoraModuleWire.decode(
                runtime.execute(LinkoraModuleWire.encode(mapOf("action" to "stop"))),
            )
            assertEquals("stopped", stopped["status"])
            val restarted = LinkoraModuleWire.decode(
                runtime.execute(LinkoraModuleWire.encode(mapOf("action" to "start", "port" to "55439"))),
            )
            assertEquals("running", restarted["status"])
            val persisted = LinkoraModuleWire.decode(
                runtime.execute(LinkoraModuleWire.encode(mapOf("action" to "sql", "query" to "SELECT value FROM $table"))),
            )
            assertEquals("ok", persisted["status"])
            assertTrue(persisted["output"].orEmpty().contains("committed"))

            val logs = LinkoraModuleWire.decode(
                runtime.execute(LinkoraModuleWire.encode(mapOf("action" to "logs"))),
            )
            assertEquals("ok", logs["status"])

            assertEquals("stopped", LinkoraModuleWire.decode(runtime.stop(null))["status"])
            val finalStatus = LinkoraModuleWire.decode(runtime.status(null))
            assertEquals("stopped", finalStatus["status"])
        } finally {
            runCatching { runtime.stop(null) }
            context.unbindService(connection)
            context.stopService(startIntent.setAction(PostgresqlRuntimeService.ACTION_STOP))
        }
    }

    @Test
    fun openActionResolvesToExportedInteractiveActivity() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val openIntent = Intent("top.linkora.runtime.postgresql.OPEN").setPackage(context.packageName)
        val resolved = context.packageManager.resolveActivity(openIntent, 0)
        assertTrue("OPEN action did not resolve to an activity", resolved != null)
        assertEquals(PostgresqlRuntimeActivity::class.java.name, resolved!!.activityInfo.name)
        assertTrue("PostgresqlRuntimeActivity must be exported for Linkora host launch", resolved.activityInfo.exported)
    }

    private class RuntimeConnection : ServiceConnection {
        val connected = CountDownLatch(1)
        @Volatile var runtime: ILinkoraRuntime? = null

        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            runtime = ILinkoraRuntime.Stub.asInterface(binder)
            connected.countDown()
        }

        override fun onServiceDisconnected(name: ComponentName) {
            runtime = null
        }
    }
}
