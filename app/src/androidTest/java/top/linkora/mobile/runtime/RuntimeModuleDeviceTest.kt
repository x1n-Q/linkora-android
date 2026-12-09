package top.linkora.mobile.runtime

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Build
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.util.Base64
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import top.linkora.module.contract.ILinkoraRuntime
import top.linkora.module.contract.LinkoraModuleWire
import top.linkora.module.contract.LinkoraPlatformContract
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Device integration tests for an installed, independently signed runtime provider. */
class RuntimeModuleDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val args get() = InstrumentationRegistry.getArguments()
    private val runtimePackage get() = args.getString(ARG_PACKAGE).orEmpty()
    private val expectedId get() = args.getString(ARG_ID).orEmpty()

    @Test
    fun installedPackageIsDiscoveredAndCompletesProtocolHandshake() {
        requireTarget()
        activateRuntime()
        val packageInfo = packageInfo(runtimePackage)
        val applicationInfo = requireNotNull(packageInfo.applicationInfo)
        assertTrue("Runtime app package is disabled", applicationInfo.enabled)
        assertFalse("The runtime must have a distinct Android UID", applicationInfo.uid == context.applicationInfo.uid)

        val services = queryRuntimeServices()
        val match = services.firstOrNull { it.serviceInfo.packageName == runtimePackage }
        assertNotNull("No runtime service was discovered with ${LinkoraPlatformContract.RUNTIME_DISCOVERY_ACTION}", match)
        val serviceInfo = requireNotNull(match).serviceInfo
        val metadata = requireNotNull(serviceInfo.metaData)
        assertEquals(expectedId, metadata.getString(LinkoraPlatformContract.META_ID))
        assertTrue(serviceInfo.exported)
        assertEquals("Runtime service permission differs from the Linkora host permission",
            context.packageManager.getPermissionInfo(contextPermission(), 0).name,
            serviceInfo.permission)
        val protocolMin = metadata.getInt(LinkoraPlatformContract.META_PROTOCOL_MIN)
        val protocolMax = metadata.getInt(LinkoraPlatformContract.META_PROTOCOL_MAX)
        assertTrue("Runtime does not advertise the requested protocol", expectedProtocol() in protocolMin..protocolMax)

        withRuntime { runtime ->
            assertEquals(expectedProtocol(), runtime.protocolVersion())
            val descriptor = LinkoraModuleWire.decodeDescriptor(runtime.descriptor())
            assertEquals(expectedId, descriptor.id)
            assertEquals("runtime", descriptor.kind.wireValue)
            assertTrue(descriptor.supportsHost())
            val required = args.getString(ARG_CAPABILITIES).orEmpty()
                .split(',').filter(String::isNotBlank).toSet()
            assertTrue("Runtime descriptor lacks required capabilities: ${required - descriptor.capabilities}",
                descriptor.capabilities.containsAll(required))
        }
    }

    @Test
    fun runtimeExecutionAndStatusRespondWithinContractLimits() {
        requireTarget()
        activateRuntime()
        val request = decodedArgument(ARG_EXECUTE_REQUEST_BASE64)
        assumeTrue("No runtime-specific execute request was configured", request.isNotBlank())
        withRuntime { runtime ->
            val response = runtime.execute(request)
            assertTrue("Runtime returned an empty execute result", response.isNotBlank())
            assertTrue("Runtime result exceeded the module payload limit", response.length <= 32 * 1024)
            val expectedField = args.getString(ARG_EXECUTE_FIELD).orEmpty()
            if (expectedField.isNotBlank()) {
                val fields = LinkoraModuleWire.decode(response)
                assertEquals(args.getString(ARG_EXECUTE_VALUE), fields[expectedField])
            }
            val status = runtime.status("")
            assertTrue("Runtime returned an empty status", status.isNotBlank())
            assertTrue("Runtime status exceeded the module payload limit", status.length <= 32 * 1024)
        }
    }

    @Test
    fun runtimePrivateFilesystemIsNotReadableByTheHost() {
        requireTarget()
        val privatePaths = listOf(
            File("/data/user/0/$runtimePackage"),
            File("/data/data/$runtimePackage"),
        )
        assertTrue(
            "The host can read runtime-private storage: ${privatePaths.filter(File::canRead)}",
            privatePaths.none(File::canRead),
        )
    }

    @Test
    fun providerCanBeReactivatedAndReboundAfterProcessStop() {
        requireTarget()
        val serviceInfo = queryRuntimeServices()
            .firstOrNull { it.serviceInfo.packageName == runtimePackage }
            ?.serviceInfo ?: throw AssertionError("Runtime service was not discoverable")
        val openAction = serviceInfo.metaData?.getString(LinkoraPlatformContract.META_OPEN_ACTION).orEmpty()
        assumeTrue("Runtime does not advertise a user activation action", openAction.isNotBlank())

        activateRuntime(openAction)
        withRuntime { runtime ->
            assertEquals(expectedProtocol(), runtime.protocolVersion())
        }
        shell("am force-stop --user current $runtimePackage")
        activateRuntime(openAction)
        withRuntime { runtime ->
            assertEquals(expectedProtocol(), runtime.protocolVersion())
            assertEquals(expectedId, LinkoraModuleWire.decodeDescriptor(runtime.descriptor()).id)
        }
    }

    @Test
    fun configuredRuntimeNetworkEndpointResponds() {
        requireTarget()
        val url = args.getString(ARG_NETWORK_URL).orEmpty()
        assumeTrue("No runtime-owned network endpoint was configured", url.isNotBlank())
        activateRuntime()
        val startRequest = decodedArgument(ARG_NETWORK_START_REQUEST_BASE64)
        if (startRequest.isNotBlank()) {
            withRuntime { runtime ->
                val response = runtime.execute(startRequest)
                assertTrue("Runtime rejected its network start request: $response", response.isNotBlank())
            }
        }
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 5_000
            connection.readTimeout = 5_000
            connection.requestMethod = "GET"
            assertEquals(args.getString(ARG_NETWORK_STATUS)?.toIntOrNull() ?: 200, connection.responseCode)
        } finally {
            connection.disconnect()
        }
    }

    @Test
    fun sqliteRuntimeBatchSupportsCrudTransactionsAndErrors() {
        requireSqliteTarget()
        val database = "linkora_device_test"
        val table = "device_test_${System.nanoTime()}"
        try {
            assertEquals("ok", sqliteBatch(database, "CREATE TABLE $table (value TEXT NOT NULL);")["status"])

            val writeAndRead = sqliteBatch(
                database,
                "BEGIN IMMEDIATE; INSERT INTO $table VALUES ('before'); " +
                    "UPDATE $table SET value = 'sqlite-device-ok'; COMMIT; " +
                    "SELECT value FROM $table;",
            )
            assertEquals("ok", writeAndRead["status"])
            assertTrue(writeAndRead["stdout"].orEmpty().contains("sqlite-device-ok"))
            assertEquals("false", writeAndRead["outputTruncated"])

            val invalidSql = sqliteBatch(database, "SELECT * FROM missing_device_test_table;")
            assertEquals("error", invalidSql["status"])
            assertTrue(invalidSql["stderr"].orEmpty().isNotBlank())

            val invalidDatabase = withRuntime { runtime ->
                val response = runtime.execute(
                    LinkoraModuleWire.encode(
                        mapOf("action" to "batch", "database" to "../escape", "sql" to "SELECT 1;"),
                    ),
                )
                LinkoraModuleWire.decode(response)
            }
            assertEquals("error", invalidDatabase["status"])
        } finally {
            runCatching { sqliteBatch(database, "DROP TABLE IF EXISTS $table;") }
        }
    }

    @Test
    fun sqliteRuntimeInteractiveSessionCanBeStopped() {
        requireSqliteTarget()
        val session = withRuntime { runtime ->
            LinkoraModuleWire.decode(
                runtime.execute(
                    LinkoraModuleWire.encode(
                        mapOf("action" to "session.open", "database" to "linkora_device_test"),
                    ),
                ),
            )
        }
        assertEquals("running", session["status"])
        val sessionId = requireNotNull(session["sessionId"])
        try {
            val input = withRuntime { runtime ->
                LinkoraModuleWire.decode(
                    runtime.execute(
                        LinkoraModuleWire.encode(
                            mapOf(
                                "action" to "session.input",
                                "sessionId" to sessionId,
                                "input" to "SELECT 'interactive-device-ok';",
                            ),
                        ),
                    ),
                )
            }
            assertEquals("running", input["status"])

            var output = ""
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
            while (System.nanoTime() < deadline && !output.contains("interactive-device-ok")) {
                output += withRuntime { runtime ->
                    LinkoraModuleWire.decode(runtime.status(sessionId))["stdout"].orEmpty()
                }
                if (!output.contains("interactive-device-ok")) Thread.sleep(100)
            }
            assertTrue("Interactive SQLite output was not returned", output.contains("interactive-device-ok"))
        } finally {
            val stopped = withRuntime { runtime -> LinkoraModuleWire.decode(runtime.stop(sessionId)) }
            assertEquals("true", stopped["stopped"])
        }
    }

    @Test
    fun sqliteRuntimeDataPersistsAcrossProviderProcessRestart() {
        requireSqliteTarget()
        val database = "linkora_device_test"
        val table = "restart_test_${System.nanoTime()}"
        val serviceInfo = queryRuntimeServices()
            .firstOrNull { it.serviceInfo.packageName == runtimePackage }
            ?.serviceInfo ?: throw AssertionError("SQLite runtime service was not discovered")
        val openAction = serviceInfo.metaData?.getString(LinkoraPlatformContract.META_OPEN_ACTION).orEmpty()
        assumeTrue("SQLite runtime has no activation action", openAction.isNotBlank())
        try {
            assertEquals("ok", sqliteBatch(database, "CREATE TABLE $table (value TEXT NOT NULL);")["status"])
            assertEquals("ok", sqliteBatch(database, "INSERT INTO $table VALUES ('persisted-device-ok');")["status"])

            shell("am force-stop --user current $runtimePackage")
            activateRuntime(openAction)

            val restored = sqliteBatch(database, "SELECT value FROM $table;")
            assertEquals("ok", restored["status"])
            assertTrue(restored["stdout"].orEmpty().contains("persisted-device-ok"))
        } finally {
            runCatching { sqliteBatch(database, "DROP TABLE IF EXISTS $table;") }
        }
    }

    private fun requireSqliteTarget() {
        requireTarget()
        assumeTrue("This test applies only to the SQLite runtime profile", args.getString(ARG_TEST_SCENARIO) == "sqlite-cli")
    }

    private fun sqliteBatch(database: String, sql: String): Map<String, String> = withRuntime { runtime ->
        LinkoraModuleWire.decode(
            runtime.execute(
                LinkoraModuleWire.encode(mapOf("action" to "batch", "database" to database, "sql" to sql)),
            ),
        )
    }

    private fun requireTarget() {
        assumeTrue(
            "Binder runtime tests do not apply to code-free runtime packs",
            args.getString(ARG_MODEL) == MODEL_BINDER,
        )
        assertTrue("runtime-package instrumentation argument is required", runtimePackage.isNotBlank())
        assertTrue("runtime-id instrumentation argument is required", expectedId.isNotBlank())
    }

    private fun activateRuntime(action: String? = null) {
        val openAction = action ?: queryRuntimeServices()
            .firstOrNull { it.serviceInfo.packageName == runtimePackage }
            ?.serviceInfo?.metaData?.getString(LinkoraPlatformContract.META_OPEN_ACTION).orEmpty()
        assumeTrue("Runtime does not advertise a user activation action", openAction.isNotBlank())
        context.startActivity(
            Intent(openAction).setPackage(runtimePackage).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        Thread.sleep(500)
    }

    private fun expectedProtocol(): Int = args.getString(ARG_PROTOCOL)?.toIntOrNull() ?: 2

    private fun decodedArgument(key: String): String = runCatching {
        String(Base64.decode(args.getString(key).orEmpty(), Base64.DEFAULT), Charsets.UTF_8)
    }.getOrDefault("")

    private fun contextPermission(): String =
        if (context.packageName.endsWith(".pccontrolqa")) {
            "top.linkora.permission.BIND_MODULE_QA"
        } else if (context.packageName.endsWith(".runtimeqa")) {
            "top.linkora.permission.BIND_MODULE_RUNTIME_QA"
        } else {
            "top.linkora.permission.BIND_MODULE"
        }

    @Suppress("DEPRECATION")
    private fun packageInfo(packageName: String) = if (Build.VERSION.SDK_INT >= 33) {
        context.packageManager.getPackageInfo(
            packageName,
            PackageManager.PackageInfoFlags.of(PackageManager.GET_META_DATA.toLong()),
        )
    } else {
        context.packageManager.getPackageInfo(packageName, PackageManager.GET_META_DATA)
    }

    @Suppress("DEPRECATION")
    private fun queryRuntimeServices(): List<ResolveInfo> {
        val intent = Intent(LinkoraPlatformContract.RUNTIME_DISCOVERY_ACTION)
        return if (Build.VERSION.SDK_INT >= 33) {
            context.packageManager.queryIntentServices(
                intent,
                PackageManager.ResolveInfoFlags.of(PackageManager.GET_META_DATA.toLong()),
            )
        } else {
            context.packageManager.queryIntentServices(intent, PackageManager.GET_META_DATA)
        }
    }

    private fun <T> withRuntime(block: (ILinkoraRuntime) -> T): T {
        val connected = CountDownLatch(1)
        var binder: IBinder? = null
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                binder = service
                connected.countDown()
            }

            override fun onServiceDisconnected(name: ComponentName) {
                binder = null
            }
        }
        val intent = Intent(LinkoraPlatformContract.RUNTIME_DISCOVERY_ACTION).setPackage(runtimePackage)
        assertTrue("Android refused the runtime service bind", context.bindService(intent, connection, Context.BIND_AUTO_CREATE))
        try {
            assertTrue("Runtime handshake timed out", connected.await(15, TimeUnit.SECONDS))
            return block(ILinkoraRuntime.Stub.asInterface(requireNotNull(binder)))
        } finally {
            runCatching { context.unbindService(connection) }
        }
    }

    private fun shell(command: String) {
        require(command.matches(Regex("[a-zA-Z0-9 ./_-]+"))) { "Unsafe device shell command." }
        instrumentation.uiAutomation.executeShellCommand(command).use { descriptor ->
            ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { it.readBytes() }
        }
    }

    private companion object {
        const val ARG_PACKAGE = "runtime-package"
        const val ARG_ID = "runtime-id"
        const val ARG_PROTOCOL = "runtime-protocol"
        const val ARG_CAPABILITIES = "runtime-capabilities"
        const val ARG_EXECUTE_REQUEST_BASE64 = "runtime-execute-request-base64"
        const val ARG_EXECUTE_FIELD = "runtime-execute-field"
        const val ARG_EXECUTE_VALUE = "runtime-execute-value"
        const val ARG_NETWORK_URL = "runtime-network-url"
        const val ARG_NETWORK_START_REQUEST_BASE64 = "runtime-network-start-request-base64"
        const val ARG_NETWORK_STATUS = "runtime-network-status"
        const val ARG_MODEL = "runtime-model"
        const val ARG_TEST_SCENARIO = "runtime-test-scenario"
        const val MODEL_BINDER = "binder_module"
    }
}
