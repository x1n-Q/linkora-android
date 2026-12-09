package top.linkora.mobile.runtime

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import top.linkora.module.contract.ILinkoraRuntime
import top.linkora.module.contract.LinkoraModuleWire
import top.linkora.module.contract.LinkoraPlatformContract

class PythonRuntimeDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val runtimePackage get() = InstrumentationRegistry.getArguments().getString("runtime-package").orEmpty()

    @Test
    fun pythonRuntimeImportsStandardLibraryAndRunsUserScript() {
        requirePythonTarget()
        val script = """
            import bz2, ctypes, json, lzma, pathlib, sqlite3, ssl, subprocess, sys, venv, zlib
            assert sqlite3.sqlite_version
            assert ssl.OPENSSL_VERSION
            child = subprocess.run([sys.executable, '-c', "print('python-child-ok')"], check=True, capture_output=True, text=True)
            assert child.stdout.strip() == 'python-child-ok'
            print(child.stdout.strip())
            pathlib.Path('runtime-state.txt').write_text('persisted-by-python', encoding='utf-8')
            print('python-runtime-smoke-ok:' + sys.version.split()[0])
        """.trimIndent()
        val result = importAndRun("python-smoke", script)
        assertEquals("0", result.status["exitCode"])
        assertTrue(result.logs.contains("python-runtime-smoke-ok:3.14.10"))
        assertTrue(result.logs.contains("python-child-ok"))
        stopRuntime()
    }

    @Test
    fun pythonPrivateFilesSurviveRuntimeProcessRestart() {
        requirePythonTarget()
        val first = importAndRun(
            "python-persist-write",
            "from pathlib import Path\nPath('qa-private-state.txt').write_text('private-state-ok', encoding='utf-8')\nprint('python-state-written')",
        )
        assertEquals("0", first.status["exitCode"])

        instrumentation.uiAutomation.executeShellCommand("am force-stop --user current $runtimePackage")
            .use { descriptor -> ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { it.readBytes() } }
        activateRuntime()
        val second = importAndRun(
            "python-persist-read",
            "from pathlib import Path\nvalue = Path('qa-private-state.txt').read_text(encoding='utf-8')\nassert value == 'private-state-ok'\nprint('python-state-restored:' + value)",
        )
        assertEquals("0", second.status["exitCode"])
        assertTrue(second.logs.contains("python-state-restored:private-state-ok"))
        stopRuntime()
    }

    @Test
    fun pythonRuntimeServesLoopbackHttpFromItsOwnProcess() {
        requirePythonTarget()
        val port = ServerSocket(0).use { it.localPort }
        val source = """
            from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
            class Handler(BaseHTTPRequestHandler):
                def do_GET(self):
                    payload = b'python-binder-loopback-ok'
                    self.send_response(200)
                    self.send_header('Content-Length', str(len(payload)))
                    self.end_headers()
                    self.wfile.write(payload)
                def log_message(self, *args):
                    pass
            server = ThreadingHTTPServer(('127.0.0.1', $port), Handler)
            print('python-http-ready:$port', flush=True)
            server.serve_forever()
        """.trimIndent()
        try {
            val scriptId = importScript("python-http-server", source)
            val ready = awaitLogs("python-http-ready:$port", 30)
            assertTrue("Python HTTP server did not report ready: $ready", ready.contains("python-http-ready:$port"))
            Socket("127.0.0.1", port).use { socket ->
                socket.soTimeout = 5_000
                socket.getOutputStream().write("GET / HTTP/1.0\r\nHost: localhost\r\n\r\n".toByteArray())
                val response = socket.getInputStream().bufferedReader().readText()
                assertTrue("Loopback response was unexpected: $response", response.contains("200 OK"))
                assertTrue("Loopback body was unexpected: $response", response.contains("python-binder-loopback-ok"))
            }
            assertTrue("Python server script was not imported", scriptId.isNotBlank())
        } finally {
            stopRuntime()
        }
    }

    private fun importAndRun(name: String, source: String): ScriptResult {
        importScript(name, source)
        val deadline = SystemClock.elapsedRealtime() + TimeUnit.SECONDS.toMillis(60)
        var state: Map<String, String> = emptyMap()
        while (SystemClock.elapsedRealtime() < deadline) {
            state = withRuntime { runtime -> LinkoraModuleWire.decode(runtime.status("")) }
            if (!state["message"].isNullOrBlank()) {
                throw AssertionError("Python script failed to start: ${state["message"]}")
            }
            if (!state["exitCode"].isNullOrBlank()) break
            SystemClock.sleep(200)
        }
        assertFalse("Python did not report process completion: $state", state["exitCode"].isNullOrBlank())
        val logs = withRuntime { runtime ->
            LinkoraModuleWire.decode(runtime.execute(LinkoraModuleWire.encode(mapOf("action" to "logs"))))["output"].orEmpty()
        }
        return ScriptResult(state, logs)
    }

    private fun importScript(name: String, source: String): String {
        val fileName = "$name.py"
        val root = File(context.cacheDir, "runtime-test-content").apply { mkdirs() }
        File(root, fileName).writeText(source)
        val uri = Uri.parse("content://${context.packageName}.runtime-test-content/$fileName")
        context.grantUriPermission(runtimePackage, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val service = Intent()
            .setClassName(runtimePackage, "top.linkora.runtime.python.PythonRuntimeService")
            .setAction(ACTION_RUN_SCRIPT)
            .setData(uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startForegroundService(service)

        val deadline = SystemClock.elapsedRealtime() + TimeUnit.SECONDS.toMillis(30)
        var state: Map<String, String> = emptyMap()
        while (SystemClock.elapsedRealtime() < deadline) {
            state = withRuntime { runtime -> LinkoraModuleWire.decode(runtime.status("")) }
            if (!state["message"].isNullOrBlank()) {
                throw AssertionError("Python script import failed: ${state["message"]}")
            }
            state["scriptId"]?.takeIf(String::isNotBlank)?.let { return it }
            SystemClock.sleep(150)
        }
        throw AssertionError("Python runtime did not import $fileName: $state")
    }

    private fun awaitLogs(marker: String, timeoutSeconds: Long): String {
        val deadline = SystemClock.elapsedRealtime() + TimeUnit.SECONDS.toMillis(timeoutSeconds)
        var output = ""
        while (SystemClock.elapsedRealtime() < deadline) {
            output = withRuntime { runtime ->
                LinkoraModuleWire.decode(runtime.execute(LinkoraModuleWire.encode(mapOf("action" to "logs"))))["output"].orEmpty()
            }
            if (output.contains(marker)) return output
            SystemClock.sleep(200)
        }
        return output
    }

    private fun activateRuntime() {
        context.startActivity(
            Intent().setClassName(runtimePackage, "top.linkora.runtime.python.PythonRuntimeActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        SystemClock.sleep(400)
    }

    private fun stopRuntime() {
        runCatching {
            withRuntime { runtime ->
                val response = LinkoraModuleWire.decode(runtime.stop(""))
                assertEquals("true", response["stopped"])
            }
        }
    }

    private fun requirePythonTarget() {
        assertTrue("This test requires the Python Binder-module profile", runtimePackage.startsWith(PYTHON_QA_PACKAGE))
    }

    private fun <T> withRuntime(block: (ILinkoraRuntime) -> T): T {
        val connected = CountDownLatch(1)
        var binder: IBinder? = null
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                binder = service
                connected.countDown()
            }
            override fun onServiceDisconnected(name: ComponentName?) {
                binder = null
            }
        }
        val intent = Intent(LinkoraPlatformContract.RUNTIME_DISCOVERY_ACTION).setPackage(runtimePackage)
        assertTrue("Could not bind Python runtime service", context.bindService(intent, connection, Context.BIND_AUTO_CREATE))
        try {
            assertTrue("Python Binder connection timed out", connected.await(15, TimeUnit.SECONDS))
            return block(ILinkoraRuntime.Stub.asInterface(requireNotNull(binder)))
        } finally {
            runCatching { context.unbindService(connection) }
        }
    }

    private data class ScriptResult(val status: Map<String, String>, val logs: String)

    private companion object {
        const val PYTHON_QA_PACKAGE = "top.linkora.runtime.python.runtimeqa"
        const val ACTION_RUN_SCRIPT = "top.linkora.runtime.python.RUN_SCRIPT"
    }
}
