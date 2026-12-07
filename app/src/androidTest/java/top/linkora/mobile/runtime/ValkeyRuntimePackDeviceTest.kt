package top.linkora.mobile.runtime

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.Collections
import java.util.concurrent.TimeUnit

/** Exercises the code-free Valkey server pack inside disposable QA-private directories. */
class ValkeyRuntimePackDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val args get() = InstrumentationRegistry.getArguments()

    @Test
    fun valkeyRuntimeAuthenticatesClientsAndServesLoopbackOnly() {
        requireValkey()
        val password = randomSecret()
        val port = freePort()
        val dataDirectory = privateDataDirectory("auth")
        val server = startServer(port, password, dataDirectory)
        try {
            awaitReady(server, port, password)
            val unauthenticated = connect(port).use { it.command("PING") }
            assertTrue("Valkey allowed an unauthenticated request: $unauthenticated",
                unauthenticated is RespError && unauthenticated.message.contains("NOAUTH"))

            RespClient(port).use { client ->
                assertEquals("OK", client.command("AUTH", password))
                assertEquals("PONG", client.command("PING"))
                assertEquals("OK", client.command("SET", "linkora:device:test", "created"))
                assertEquals("created", client.command("GET", "linkora:device:test"))
                assertEquals("OK", client.command("SET", "linkora:device:expiry", "short", "PX", "700"))
                Thread.sleep(1_000)
                assertEquals(null, client.command("GET", "linkora:device:expiry"))
            }

            val interfaces = NetworkInterface.getNetworkInterfaces()
            val externalIpv4 = if (interfaces == null) emptyList() else Collections.list(interfaces)
                .flatMap { network -> Collections.list(network.inetAddresses) }
                .filterIsInstance<Inet4Address>()
                .filterNot { it.isLoopbackAddress || it.isLinkLocalAddress }
                .distinctBy { it.hostAddress }
            externalIpv4.forEach { address ->
                val socket = Socket()
                try {
                    socket.connect(InetSocketAddress(address, port), 300)
                    throw AssertionError("Valkey accepted a connection on non-loopback address $address")
                } catch (_: IOException) {
                    // The server is deliberately bound only to 127.0.0.1.
                } finally {
                    runCatching { socket.close() }
                }
            }
        } finally {
            stopServer(server, port, password)
            dataDirectory.deleteRecursively()
        }
    }

    @Test
    fun valkeyRuntimeAofPersistsDataAfterRestart() {
        requireValkey()
        val password = randomSecret()
        val port = freePort()
        val dataDirectory = privateDataDirectory("aof")
        var first = startServer(port, password, dataDirectory)
        try {
            awaitReady(first, port, password)
            RespClient(port, password).use { client ->
                assertEquals("OK", client.command("SET", "linkora:restart", "survived"))
            }
            stopServer(first, port, password)
            first = startServer(port, password, dataDirectory)
            awaitReady(first, port, password)
            RespClient(port, password).use { client ->
                assertEquals("survived", client.command("GET", "linkora:restart"))
            }
        } finally {
            stopServer(first, port, password)
            dataDirectory.deleteRecursively()
        }
    }

    @Test
    fun valkeyRuntimeStopsCleanlyAndStartsAgain() {
        requireValkey()
        val password = randomSecret()
        val port = freePort()
        val dataDirectory = privateDataDirectory("lifecycle")
        var process = startServer(port, password, dataDirectory)
        try {
            awaitReady(process, port, password)
            assertTrue("Valkey server process exited before shutdown", process.isAlive)
            stopServer(process, port, password)
            assertFalse("Valkey server did not stop", process.isAlive)
            process = startServer(port, password, dataDirectory)
            awaitReady(process, port, password)
            RespClient(port, password).use { assertEquals("PONG", it.command("PING")) }
        } finally {
            stopServer(process, port, password)
            dataDirectory.deleteRecursively()
        }
    }

    @Test
    fun valkeyRuntimeEnforcesNoEvictionMemoryLimit() {
        requireValkey()
        val password = randomSecret()
        val port = freePort()
        val dataDirectory = privateDataDirectory("memory")
        val process = startServer(port, password, dataDirectory, maxMemory = "16mb")
        try {
            awaitReady(process, port, password)
            val value = "v".repeat(512 * 1024)
            RespClient(port, password).use { client ->
                assertEquals("OK", client.command("SET", "linkora:memory:preserved", "yes"))
                var rejectedKey: String? = null
                for (index in 0 until 64) {
                    val key = "linkora:memory:$index"
                    val response = client.command("SET", key, value)
                    if (response is RespError && response.message.contains("OOM command not allowed")) {
                        rejectedKey = key
                        break
                    }
                    assertEquals("OK", response)
                }
                assertNotNull("Valkey accepted writes beyond maxmemory with noeviction", rejectedKey)
                assertEquals(null, client.command("GET", requireNotNull(rejectedKey)))
                assertEquals("yes", client.command("GET", "linkora:memory:preserved"))
            }
        } finally {
            stopServer(process, port, password)
            dataDirectory.deleteRecursively()
        }
    }

    @Test
    fun valkeyRuntimeStoresPersistenceInsideConfiguredPrivateDirectory() {
        requireValkey()
        val password = randomSecret()
        val port = freePort()
        val dataDirectory = privateDataDirectory("filesystem")
        val process = startServer(port, password, dataDirectory)
        try {
            awaitReady(process, port, password)
            RespClient(port, password).use {
                assertEquals("OK", it.command("SET", "linkora:private-file", "written"))
            }
            stopServer(process, port, password)
            val root = dataDirectory.canonicalFile.toPath()
            val files = dataDirectory.walkTopDown().filter(File::isFile).toList()
            assertTrue("Valkey did not create persistence data under its configured directory", files.isNotEmpty())
            files.forEach { file ->
                assertTrue("Valkey wrote outside its private data directory: $file",
                    file.canonicalFile.toPath().startsWith(root))
            }
            assertTrue("Valkey AOF files were not stored in the configured append directory",
                files.any { it.path.contains("appendonlydir") })
        } finally {
            stopServer(process, port, password)
            dataDirectory.deleteRecursively()
        }
    }

    private fun requireValkey() {
        assumeTrue("Valkey device adapter is not selected", args.getString(ARG_SCENARIO) == VALKEY_SCENARIO)
        assertEquals("top.linkora.runtime.valkey", args.getString(ARG_PACKAGE))
        assertEquals("libvalkey_runtime.so", args.getString(ARG_EXECUTABLE))
    }

    private fun privateDataDirectory(label: String): File =
        File(context.cacheDir, "valkey-device-$label-${System.nanoTime()}").apply {
            check(mkdirs() || isDirectory) { "Could not create private Valkey test directory." }
        }

    private fun startServer(port: Int, password: String, dataDirectory: File, maxMemory: String = "32mb"): Process {
        val application = context.packageManager.getApplicationInfo(args.getString(ARG_PACKAGE).orEmpty(), 0)
        val executable = File(requireNotNull(application.nativeLibraryDir), args.getString(ARG_EXECUTABLE).orEmpty())
        assertTrue("Installed Valkey server is not executable", executable.canExecute())
        val marker = File(context.cacheDir, args.getString(ARG_PID_FILE).orEmpty().substringAfterLast('/'))
        val log = File(context.cacheDir, "valkey-device-${System.nanoTime()}.log")
        val serverArguments = listOf(
            "--bind", "127.0.0.1", "--port", port.toString(),
            "--protected-mode", "yes", "--requirepass", password,
            "--dir", dataDirectory.absolutePath, "--dbfilename", "dump.rdb",
            "--appendonly", "yes", "--appenddirname", "appendonlydir",
            "--appendfilename", "appendonly.aof", "--appendfsync", "always",
            "--save", "", "--daemonize", "no", "--logfile", "",
            "--maxmemory", maxMemory, "--maxmemory-policy", "noeviction",
        )
        val shell = "echo \$\$ > ${shellQuote(marker.absolutePath)}; exec " +
            (listOf(executable.absolutePath) + serverArguments).joinToString(" ", transform = ::shellQuote)
        return ProcessBuilder("/system/bin/sh", "-c", shell)
            .directory(context.cacheDir)
            .redirectErrorStream(true)
            .redirectOutput(log)
            .start()
    }

    private fun awaitReady(process: Process, port: Int, password: String) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
        var last: Throwable? = null
        while (System.nanoTime() < deadline && process.isAlive) {
            try {
                RespClient(port, password).use { assertEquals("PONG", it.command("PING")) }
                return
            } catch (error: Throwable) {
                last = error
                Thread.sleep(150)
            }
        }
        throw AssertionError("Valkey did not start on 127.0.0.1:$port", last)
    }

    private fun stopServer(process: Process, port: Int, password: String) {
        if (process.isAlive) {
            runCatching { RespClient(port, password).use { it.command("SHUTDOWN", "NOSAVE") } }
            if (!process.waitFor(10, TimeUnit.SECONDS)) process.destroy()
            if (!process.waitFor(3, TimeUnit.SECONDS)) process.destroyForcibly()
        }
        File(context.cacheDir, args.getString(ARG_PID_FILE).orEmpty().substringAfterLast('/')).delete()
    }

    private fun connect(port: Int): RespClient = RespClient(port)
    private fun freePort(): Int = ServerSocket(0).use { it.localPort }
    private fun randomSecret(): String = ByteArray(32).also { SecureRandom().nextBytes(it) }
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }
    private fun shellQuote(value: String): String = "'${value.replace("'", "'\"'\"'")}'"

    private class RespClient(port: Int, password: String? = null) : AutoCloseable {
        private val socket = Socket().apply {
            soTimeout = 2_000
            connect(InetSocketAddress("127.0.0.1", port), 1_000)
        }
        private val input = BufferedInputStream(socket.getInputStream())
        private val output = socket.getOutputStream()

        init {
            if (password != null) assertEquals("OK", command("AUTH", password))
        }

        fun command(vararg values: String): Any? {
            output.write("*${values.size}\r\n".toByteArray(Charsets.US_ASCII))
            values.forEach { value ->
                val bytes = value.toByteArray(Charsets.UTF_8)
                output.write("\$${bytes.size}\r\n".toByteArray(Charsets.US_ASCII))
                output.write(bytes)
                output.write(CRLF)
            }
            output.flush()
            return readResponse()
        }

        private fun readResponse(): Any? {
            val prefix = input.read()
            if (prefix < 0) throw IOException("Valkey closed the RESP connection.")
            val line = readLine()
            return when (prefix.toChar()) {
                '+' -> line
                '-' -> RespError(line)
                ':' -> line.toLong()
                '$' -> {
                    val size = line.toInt()
                    if (size < 0) null else ByteArray(size).also(::readFully)
                        .toString(Charsets.UTF_8).also { readCrlf() }
                }
                '*' -> {
                    val count = line.toInt()
                    if (count < 0) null else List(count) { readResponse() }
                }
                else -> throw IOException("Unsupported RESP response prefix: ${prefix.toChar()}")
            }
        }

        private fun readLine(): String {
            val bytes = ArrayList<Byte>()
            while (true) {
                val value = input.read()
                if (value < 0) throw IOException("Unexpected EOF in RESP line.")
                if (value == '\r'.code) {
                    if (input.read() != '\n'.code) throw IOException("Malformed RESP line ending.")
                    return bytes.toByteArray().toString(Charsets.UTF_8)
                }
                bytes += value.toByte()
            }
        }

        private fun readCrlf() {
            if (input.read() != '\r'.code || input.read() != '\n'.code) {
                throw IOException("Malformed RESP bulk string ending.")
            }
        }

        private fun readFully(destination: ByteArray) {
            var offset = 0
            while (offset < destination.size) {
                val count = input.read(destination, offset, destination.size - offset)
                if (count < 0) throw IOException("Unexpected EOF in RESP bulk string.")
                offset += count
            }
        }

        override fun close() = socket.close()

        private companion object {
            val CRLF = byteArrayOf('\r'.code.toByte(), '\n'.code.toByte())
        }
    }

    private data class RespError(val message: String)

    private companion object {
        const val ARG_SCENARIO = "runtime-test-scenario"
        const val ARG_PACKAGE = "runtime-package"
        const val ARG_EXECUTABLE = "runtime-executable"
        const val ARG_PID_FILE = "runtime-resource-process-pid-file"
        const val VALKEY_SCENARIO = "valkey-server"
    }
}
