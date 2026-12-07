package top.linkora.mobile.runtime

import android.content.pm.PackageManager
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.SocketException
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** Exercises the installed, code-free NGINX pack through the shared native-pack adapter. */
class NginxRuntimePackDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val args get() = InstrumentationRegistry.getArguments()

    @Test
    fun nginxRuntimeValidatesPackagedConfigAndWritesPid() {
        requireNginx()
        val fixture = createFixture()
        try {
            val check = runNginx(listOf("-t", "-p", fixture.prefix.absolutePath + File.separator,
                "-c", fixture.config.absolutePath))
            assertTrue("NGINX rejected the APK configuration: ${check.output}",
                check.output.contains("syntax is ok") && check.output.contains("test is successful"))

            val process = start(fixture)
            fixture.process = process
            try {
                assertEquals(200, request(fixture.port, "GET").status)
                assertTrue("NGINX did not write its PID inside the test-private prefix", fixture.pidFile.isFile)
                assertTrue("Resource sampler PID marker was not written", fixture.pidMarker.isFile)
            } finally {
                stop(fixture, process)
                fixture.process = null
            }
        } finally {
            fixture.close()
        }
    }

    @Test
    fun nginxRuntimeStopsAndRestarts() {
        requireNginx()
        val fixture = createFixture()
        try {
            val first = start(fixture)
            fixture.process = first
            assertEquals(200, request(fixture.port, "GET").status)
            stop(fixture, first)
            fixture.process = null
            assertFalse("NGINX master remained alive after stop", first.isAlive)

            val restarted = start(fixture)
            fixture.process = restarted
            assertEquals("linkora-nginx-runtime-device-test-ok", request(fixture.port, "GET").body)
            assertTrue("NGINX did not remain alive after restart", restarted.isAlive)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun nginxRuntimeRetainsDocumentAcrossRestart() {
        requireNginx()
        val fixture = createFixture(persistent = true)
        try {
            val first = start(fixture)
            fixture.process = first
            assertEquals("linkora-nginx-runtime-device-test-ok", request(fixture.port, "GET").body)
            stop(fixture, first)
            fixture.process = null
            assertTrue("Static document was lost when the server stopped", fixture.document.isFile)

            val restarted = start(fixture)
            fixture.process = restarted
            assertEquals("linkora-nginx-runtime-device-test-ok", request(fixture.port, "GET").body)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun nginxRuntimeServesLoopbackAndRejectsPost() {
        requireNginx()
        val fixture = createFixture()
        try {
            val process = start(fixture)
            fixture.process = process
            val response = request(fixture.port, "GET")
            assertEquals(200, response.status)
            assertEquals("linkora-nginx-runtime-device-test-ok", response.body)

            val denied = request(fixture.port, "POST")
            assertEquals("Default NGINX config must reject non-read methods", 403, denied.status)
            assertTrue("NGINX exited during the loopback checks", process.isAlive)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun nginxRuntimeProxyLogsAndGracefullyReloads() {
        requireNginx()
        val upstream = LoopbackUpstream()
        val fixture = createFixture(proxyPort = upstream.port)
        try {
            val first = start(fixture)
            fixture.process = first

            val proxied = request(fixture.port, "GET", "/proxy/check?token=must-not-be-logged")
            assertEquals(200, proxied.status)
            assertEquals(UPSTREAM_BODY, proxied.body)
            assertEquals(403, request(fixture.port, "POST", "/proxy/").status)
            awaitFileText(fixture.accessLog, "POST 403")
            assertTrue("Access log should not include query credentials",
                !fixture.accessLog.readText().contains("must-not-be-logged"))
            awaitFileText(fixture.errorLog, "start worker process")

            val secondRoot = File(fixture.prefix, "html-v2")
            check(secondRoot.mkdirs())
            File(secondRoot, "index.html").writeText(RELOADED_BODY)
            val oldConfig = fixture.config.readText()
            assertTrue("Test config did not contain its initial document root", oldConfig.contains("root html;"))
            fixture.config.writeText(oldConfig.replace("root html;", "root html-v2;"))
            runNginx(listOf("-p", fixture.prefix.absolutePath + File.separator,
                "-c", fixture.config.absolutePath, "-s", "reload"))

            val reloadDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
            var reloadedBody = ""
            while (System.nanoTime() < reloadDeadline && reloadedBody != RELOADED_BODY) {
                reloadedBody = request(fixture.port, "GET").body
                if (reloadedBody != RELOADED_BODY) Thread.sleep(100)
            }
            assertEquals("NGINX did not serve the new root after SIGHUP", RELOADED_BODY, reloadedBody)
            awaitFileText(fixture.errorLog, "SIGHUP")

            stop(fixture, first)
            fixture.process = null
            assertFalse("NGINX master remained alive after graceful shutdown", first.isAlive)

            val restarted = start(fixture)
            fixture.process = restarted
            assertEquals(RELOADED_BODY, request(fixture.port, "GET").body)
            assertTrue("NGINX exited after restart", restarted.isAlive)
        } finally {
            fixture.close()
            upstream.close()
        }
    }

    private data class Response(val status: Int, val body: String)
    private data class CommandResult(val exitCode: Int, val output: String)

    private inner class ServerFixture(
        val prefix: File,
        val port: Int,
        val document: File,
        val config: File,
        val pidMarker: File,
    ) {
        val pidFile = File(prefix, "logs/nginx.pid")
        val accessLog = File(prefix, "logs/access.log")
        val errorLog = File(prefix, "logs/error.log")
        var process: Process? = null

        fun close() {
            process?.takeIf { it.isAlive }?.let { stop(this, it) }
            process = null
            pidMarker.delete()
            check(prefix.deleteRecursively()) { "Could not clean the disposable NGINX test prefix." }
        }
    }

    private fun requireNginx() {
        assertEquals("nginx-cli", args.getString(ARG_SCENARIO))
        assertEquals("nginx/1.30.8", args.getString(ARG_VERSION_TEXT))
        assertTrue("The runtime package is required", args.getString(ARG_PACKAGE).orEmpty().isNotBlank())
        assertTrue("The APK-derived NGINX config digest is missing",
            args.getString(ARG_CONFIG_SHA256).orEmpty().matches(Regex("[a-f0-9]{64}")))
        assertTrue("Resource sampler PID marker is missing", args.getString(ARG_PID_FILE).orEmpty().isNotBlank())
    }

    private fun createFixture(persistent: Boolean = false, proxyPort: Int? = null): ServerFixture {
        val root = if (persistent) context.filesDir else context.cacheDir
        val prefix = File(root, "runtime-nginx-device-${System.nanoTime()}")
        check(prefix.mkdirs()) { "Could not create a private NGINX test prefix." }
        val html = File(prefix, "html")
        val logs = File(prefix, "logs")
        check(html.mkdirs() && logs.mkdirs()) { "Could not initialize the private NGINX prefix." }
        val port = ServerSocket(0).use { it.localPort }
        val doc = File(html, "index.html").apply { writeText(EXPECTED_BODY) }
        val configText = packagedConfig()
        assertTrue("Reviewed NGINX configuration must listen only on IPv4 loopback",
            Regex("(?m)^\\s*listen\\s+127\\.0\\.0\\.1:8080;\\s*$").containsMatchIn(configText))
        var configured = configText.replace("listen 127.0.0.1:8080;", "listen 127.0.0.1:$port;")
        assertFalse("NGINX config unexpectedly contains more than one listener",
            configured.contains("listen 127.0.0.1:8080;"))
        if (proxyPort != null) {
            val location = """        location /proxy/ {
            limit_except GET HEAD {
                deny all;
            }
            proxy_pass http://127.0.0.1:$proxyPort/;
        }

"""
            assertTrue("Default config has no server location insertion point", configured.contains("        location / {"))
            configured = configured.replace("        location / {", location + "        location / {")
        }
        val config = File(File(prefix, "conf").apply { check(mkdirs()) }, "nginx.conf")
        config.writeText(configured)
        val markerPath = args.getString(ARG_PID_FILE).orEmpty()
        assertTrue("PID marker must stay within the QA app cache", markerPath.matches(Regex("cache/[A-Za-z0-9_.-]+")))
        val marker = File(context.cacheDir, markerPath.substringAfter('/'))
        marker.delete()
        return ServerFixture(prefix, port, doc, config, marker)
    }

    private fun packagedConfig(): String {
        val encoded = args.getString(ARG_CONFIG_BASE64).orEmpty()
        val bytes = android.util.Base64.decode(encoded, android.util.Base64.DEFAULT)
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        assertEquals("Installed config bytes differ from the config asset in the candidate APK",
            args.getString(ARG_CONFIG_SHA256), digest)
        return String(bytes, Charsets.UTF_8)
    }

    private fun start(fixture: ServerFixture): Process {
        val command = listOf(
            executable().absolutePath,
            "-p", fixture.prefix.absolutePath + File.separator,
            "-c", fixture.config.absolutePath,
            "-g", "daemon off;",
        )
        val shell = "echo $$ > ${quote(fixture.pidMarker.absolutePath)}; exec " + command.joinToString(" ", transform = ::quote)
        return ProcessBuilder("/system/bin/sh", "-c", shell)
            .directory(fixture.prefix)
            .redirectErrorStream(true)
            .redirectOutput(File(fixture.prefix, "logs/process.log"))
            .start()
    }

    private fun runNginx(arguments: List<String>): CommandResult {
        val output = File(context.cacheDir, "nginx-config-check-${System.nanoTime()}.log")
        val process = ProcessBuilder(listOf(executable().absolutePath) + arguments)
            .directory(context.cacheDir)
            .redirectErrorStream(true)
            .redirectOutput(output)
            .start()
        val result = try {
            assertTrue("NGINX command timed out", process.waitFor(15, TimeUnit.SECONDS))
            CommandResult(process.exitValue(), output.readText())
        } finally {
            if (process.isAlive) process.destroyForcibly()
            output.delete()
        }
        assertEquals("NGINX command failed: ${result.output}", 0, result.exitCode)
        return result
    }

    private fun request(port: Int, method: String, path: String = "/"): Response {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
        var lastError: Throwable? = null
        while (System.nanoTime() < deadline) {
            val connection = URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 500
                connection.readTimeout = 1_000
                connection.requestMethod = method
                if (method == "POST") {
                    connection.doOutput = true
                    connection.outputStream.use { it.write("denied".toByteArray()) }
                }
                val status = connection.responseCode
                val stream = if (status >= 400) connection.errorStream else connection.inputStream
                return Response(status, stream?.bufferedReader()?.use { it.readText() }.orEmpty())
            } catch (error: Exception) {
                lastError = error
                Thread.sleep(200)
            } finally {
                connection.disconnect()
            }
        }
        throw AssertionError("NGINX did not answer $method on 127.0.0.1:$port", lastError)
    }

    private fun stop(fixture: ServerFixture, process: Process) {
        if (process.isAlive) {
            runNginx(listOf("-p", fixture.prefix.absolutePath + File.separator,
                "-c", fixture.config.absolutePath, "-s", "quit"))
            if (!process.waitFor(10, TimeUnit.SECONDS)) {
                process.destroy()
                if (!process.waitFor(3, TimeUnit.SECONDS)) process.destroyForcibly()
            }
        }
        assertTrue("NGINX process did not stop", !process.isAlive)
        assertFalse("NGINX PID file remained after graceful shutdown", fixture.pidFile.exists())
    }

    private fun awaitFileText(file: File, expected: String) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (System.nanoTime() < deadline) {
            if (file.isFile && file.readText().contains(expected)) return
            Thread.sleep(50)
        }
        assertTrue("${file.name} did not contain expected entry: $expected", file.isFile && file.readText().contains(expected))
    }

    private class LoopbackUpstream : AutoCloseable {
        private val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = server.localPort
        private val worker = Thread({
            while (!server.isClosed) {
                val client = try {
                    server.accept()
                } catch (_: SocketException) {
                    break
                }
                try {
                    client.use { socket ->
                        socket.soTimeout = 2_000
                        val reader = socket.getInputStream().bufferedReader()
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                        }
                        val body = UPSTREAM_BODY.toByteArray(Charsets.UTF_8)
                        val header = "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                            .toByteArray(Charsets.US_ASCII)
                        socket.getOutputStream().apply {
                            write(header)
                            write(body)
                            flush()
                        }
                    }
                } catch (_: IOException) {
                    continue
                }
            }
        }, "nginx-proxy-test-upstream").apply {
            isDaemon = true
            start()
        }

        override fun close() {
            server.close()
            worker.join(2_000)
        }
    }

    private fun executable(): File {
        val packageName = args.getString(ARG_PACKAGE).orEmpty()
        @Suppress("DEPRECATION")
        val appInfo = if (Build.VERSION.SDK_INT >= 33) {
            context.packageManager.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
        } else {
            context.packageManager.getApplicationInfo(packageName, 0)
        }
        return File(requireNotNull(appInfo.nativeLibraryDir), "libnginx_runtime.so").also {
            assertTrue("Installed NGINX executable is missing or non-executable", it.isFile && it.canExecute())
        }
    }

    private fun quote(value: String): String = "'${value.replace("'", "'\"'\"'")}'"

    private companion object {
        const val ARG_SCENARIO = "runtime-test-scenario"
        const val ARG_PACKAGE = "runtime-package"
        const val ARG_VERSION_TEXT = "runtime-expected-version-text"
        const val ARG_CONFIG_BASE64 = "runtime-network-config-base64"
        const val ARG_CONFIG_SHA256 = "runtime-network-config-sha256"
        const val ARG_PID_FILE = "runtime-resource-process-pid-file"
        const val EXPECTED_BODY = "linkora-nginx-runtime-device-test-ok"
        const val RELOADED_BODY = "linkora-nginx-runtime-reloaded-ok"
        const val UPSTREAM_BODY = "linkora-nginx-runtime-proxy-ok"
    }
}
