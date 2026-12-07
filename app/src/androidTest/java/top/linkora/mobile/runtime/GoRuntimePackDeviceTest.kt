package top.linkora.mobile.runtime

import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.util.Collections
import java.util.concurrent.TimeUnit

/** Exercises the Go-produced code-free executable through the shared pack test framework. */
class GoRuntimePackDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val args get() = InstrumentationRegistry.getArguments()
    private var processOutput: File? = null

    @Test
    fun goRuntimeServesLoopbackOnlyAndReportsAndroidVersion() {
        requireGo()
        val port = freePort()
        val logFile = privateLogFile()
        val process = startServer(port, logFile)
        try {
            val response = awaitResponse(port, "/healthz")
            assertEquals(200, response.first)
            val health = JSONObject(response.second)
            assertEquals("ok", health.getString("status"))
            assertEquals("go", health.getString("runtime"))
            assertEquals(args.getString(ARG_VERSION), health.getString("version"))
            assertEquals("android", health.getString("os"))
            assertEquals("arm64", health.getString("arch"))
            assertEquals(405, request(port, "POST", "/healthz").first)

            val interfaces = NetworkInterface.getNetworkInterfaces()
            val externalAddresses = if (interfaces == null) emptyList() else Collections.list(interfaces)
                .flatMap { network -> Collections.list(network.inetAddresses) }
                .filterIsInstance<Inet4Address>()
                .filterNot { it.isLoopbackAddress || it.isLinkLocalAddress }
                .distinctBy { it.hostAddress }
            externalAddresses.forEach { address ->
                val socket = Socket()
                try {
                    socket.connect(InetSocketAddress(address, port), 300)
                    throw AssertionError("Go HTTP server accepted a non-loopback connection on $address")
                } catch (_: IOException) {
                    // The candidate is intentionally bound to 127.0.0.1 only.
                } finally {
                    runCatching { socket.close() }
                }
            }
        } finally {
            stop(process)
            logFile.delete()
            marker().delete()
        }
    }

    @Test
    fun goRuntimeStopsAndRestartsCleanly() {
        requireGo()
        val port = freePort()
        val logFile = privateLogFile()
        var process = startServer(port, logFile)
        try {
            assertEquals(200, awaitResponse(port, "/version").first)
            stop(process)
            assertFalse("Go server remained alive after SIGTERM", process.isAlive)
            process = startServer(port, logFile)
            assertEquals(200, awaitResponse(port, "/healthz").first)
            stop(process)
            assertFalse("Restarted Go server remained alive after SIGTERM", process.isAlive)
        } finally {
            stop(process)
            logFile.delete()
            marker().delete()
        }
    }

    @Test
    fun goRuntimeWritesStartupLogInsideHostPrivateStorage() {
        requireGo()
        val port = freePort()
        val logFile = privateLogFile()
        val process = startServer(port, logFile)
        try {
            assertEquals(200, awaitResponse(port, "/healthz").first)
            assertTrue("Go server did not create its configured app-private log", logFile.isFile)
            assertTrue("Go server log did not record its listener", logFile.readText().contains("LISTEN_ADDR=127.0.0.1:$port"))
            assertTrue("Go server log is outside the host private files directory",
                logFile.canonicalFile.toPath().startsWith(context.filesDir.canonicalFile.toPath()))
        } finally {
            stop(process)
            logFile.delete()
            marker().delete()
        }
    }

    @Test
    fun goRuntimeLogPersistsAcrossProcessRestart() {
        requireGo()
        val port = freePort()
        val logFile = privateLogFile()
        var process = startServer(port, logFile)
        try {
            assertEquals(200, awaitResponse(port, "/healthz").first)
            stop(process)
            assertEquals(1, logFile.readLines().count { it.contains("LISTEN_ADDR=") })

            process = startServer(port, logFile)
            assertEquals(200, awaitResponse(port, "/version").first)
            stop(process)
            assertEquals("Go startup logs did not persist across process restarts", 2,
                logFile.readLines().count { it.contains("LISTEN_ADDR=") })
        } finally {
            stop(process)
            logFile.delete()
            marker().delete()
        }
    }

    private fun requireGo() {
        assumeTrue("Go pack adapter is not selected", args.getString(ARG_SCENARIO) == GO_SCENARIO)
        assertEquals("top.linkora.runtime.go", args.getString(ARG_PACKAGE))
        assertEquals("libgo_runtime.so", args.getString(ARG_EXECUTABLE))
        assertEquals("go${args.getString(ARG_VERSION)}", args.getString(ARG_VERSION_TEXT))
    }

    private fun startServer(port: Int, logFile: File): Process {
        val application = context.packageManager.getApplicationInfo(args.getString(ARG_PACKAGE).orEmpty(), 0)
        val executable = File(requireNotNull(application.nativeLibraryDir), args.getString(ARG_EXECUTABLE).orEmpty())
        assertTrue("Installed Go executable is not executable", executable.canExecute())
        val argsJson = args.getString(ARG_NETWORK_ARGS).orEmpty()
        assertTrue("Go network arguments are missing", argsJson.isNotBlank())
        val configured = org.json.JSONArray(String(android.util.Base64.decode(argsJson, android.util.Base64.DEFAULT)))
        val runtimeArguments = (0 until configured.length()).map { index ->
            configured.getString(index).replace("{port}", port.toString())
        }
        assertTrue("Test server must bind IPv4 loopback", runtimeArguments.any { it == "127.0.0.1:$port" })
        val command = listOf(executable.absolutePath) + runtimeArguments + listOf("-log-file", logFile.absolutePath)
        val shell = "echo \$\$ > ${shellQuote(marker().absolutePath)}; exec " + command.joinToString(" ", transform = ::shellQuote)
        processOutput = File(context.cacheDir, "go-device-${System.nanoTime()}.log")
        return ProcessBuilder("/system/bin/sh", "-c", shell)
            .directory(context.cacheDir)
            .redirectErrorStream(true)
            .redirectOutput(requireNotNull(processOutput))
            .start()
    }

    private fun request(port: Int, method: String, path: String): Pair<Int, String> {
        val connection = URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = 1_000
            connection.readTimeout = 2_000
            connection.requestMethod = method
            val status = connection.responseCode
            val stream = if (status >= 400) connection.errorStream else connection.inputStream
            status to stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        } finally {
            connection.disconnect()
        }
    }

    private fun awaitResponse(port: Int, path: String): Pair<Int, String> {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
        var last: Throwable? = null
        while (System.nanoTime() < deadline) {
            try {
                return request(port, "GET", path)
            } catch (error: Throwable) {
                last = error
                Thread.sleep(100)
            }
        }
        throw AssertionError("Go server did not answer 127.0.0.1:$port$path", last)
    }

    private fun stop(process: Process) {
        if (process.isAlive) {
            process.destroy()
            if (!process.waitFor(10, TimeUnit.SECONDS)) process.destroyForcibly()
            if (!process.waitFor(3, TimeUnit.SECONDS)) {
                throw AssertionError("Go runtime process did not terminate")
            }
        }
        assertFalse("Go runtime child stayed alive after stop", process.isAlive)
        processOutput?.delete()
        processOutput = null
    }

    private fun marker() = File(context.cacheDir, args.getString(ARG_PID_FILE).orEmpty().substringAfterLast('/'))

    private fun privateLogFile() = File(context.filesDir, "go-runtime-device-${System.nanoTime()}.log")

    private fun freePort(): Int = ServerSocket(0).use { it.localPort }

    private fun shellQuote(value: String): String = "'${value.replace("'", "'\"'\"'")}'"

    private companion object {
        const val ARG_PACKAGE = "runtime-package"
        const val ARG_EXECUTABLE = "runtime-executable"
        const val ARG_VERSION = "runtime-version"
        const val ARG_VERSION_TEXT = "runtime-expected-version-text"
        const val ARG_SCENARIO = "runtime-test-scenario"
        const val ARG_NETWORK_ARGS = "runtime-networkArguments"
        const val ARG_PID_FILE = "runtime-resource-process-pid-file"
        const val GO_SCENARIO = "go-http"
    }
}
