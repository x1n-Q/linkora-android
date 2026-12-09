package top.linkora.mobile.runtime

import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process as AndroidProcess
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.AfterClass
import top.linkora.mobile.connector.TunnelConnectorState
import top.linkora.mobile.connector.TunnelConnectorStatus
import top.linkora.mobile.node.NodeRuntimeStatus
import top.linkora.mobile.php.PhpRuntimePhase
import top.linkora.mobile.php.PhpRuntimeService
import top.linkora.mobile.php.PhpRuntimeStatus
import top.linkora.mobile.project.ProjectKind
import top.linkora.mobile.project.ProjectWorkspaceManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.net.InetSocketAddress
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

/** Exercises a code-free pack as a native executable launched by the Linkora host. */
class CodeFreeRuntimePackDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val testContext = instrumentation.context
    private val args get() = InstrumentationRegistry.getArguments()

    @Test
    fun codeFreeRuntimePackIsDiscoveredAndIntegrityVerified() {
        requirePack()
        val info = packageInfo(runtimePackage)
        val application = requireNotNull(info.applicationInfo)
        val metadata = requireNotNull(application.metaData)

        assertTrue("Runtime pack is disabled", application.enabled)
        assertTrue("Runtime packs must not contain Android code", application.flags and
            android.content.pm.ApplicationInfo.FLAG_HAS_CODE == 0)
        assertFalse("Runtime pack must keep an independent package UID",
            application.uid == context.applicationInfo.uid)
        assertTrue("Code-free packs must not declare components",
            info.activities.isNullOrEmpty() && info.services.isNullOrEmpty() &&
                info.receivers.isNullOrEmpty() && info.providers.isNullOrEmpty())
        assertEquals(runtimeId, metadata.getString("top.linkora.runtime.ID"))
        assertEquals(expectedProtocol(), metadata.getInt("top.linkora.runtime.PROTOCOL", -1))
        assertEquals(runtimeVersion, metadata.getString("top.linkora.runtime.VERSION"))
        assertEquals(runtimeAbi, metadata.getString("top.linkora.runtime.ABI"))
        assertTrue("Runtime ABI is not supported by this device", runtimeAbi in Build.SUPPORTED_ABIS)
        assertEquals(executableName, metadata.getString("top.linkora.runtime.EXECUTABLE"))

        val executable = executable()
        assertTrue("Installed native runtime is missing", executable.isFile)
        assertTrue("Installed native runtime is not executable", executable.canExecute())
        assertEquals(expectedNativeSha256, executable.sha256())
        val expectedLibraries = nativeLibraryHashes()
        if (expectedLibraries.isNotEmpty()) {
            val nativeDirectory = File(application.nativeLibraryDir)
            assertTrue("Python pack did not expose its native libraries", expectedLibraries.size >= 50)
            expectedLibraries.forEach { (name, hash) ->
                val library = File(nativeDirectory, name)
                assertTrue("Installed runtime library is missing: $name", library.isFile)
                assertEquals("Installed runtime library integrity mismatch: $name", hash, library.sha256())
            }
        }
        if (args.getString(ARG_ASSET_NAME).orEmpty().isNotBlank()) pythonHomeDirectory()
    }

    @Test
    fun officialRuntimePackReleasePassesCoreTrustInspectionWhenInstalled() {
        requirePack()
        val release = RuntimePackCatalog.release(runtimeId)
        assumeTrue("No official release metadata exists for this runtime", release != null)
        val artifact = requireNotNull(release).artifacts.firstOrNull { it.abi == runtimeAbi }
        assumeTrue("No official release artifact exists for ABI $runtimeAbi", artifact != null)
        val installedArchive = File(requireNotNull(packageInfo(runtimePackage).applicationInfo).sourceDir)
        assumeTrue(
            "Installed artifact is a local candidate; official signer/archive trust is tested only for the exact catalogued release APK",
            installedArchive.sha256() == requireNotNull(artifact).archiveSha256,
        )

        val inspection = RuntimePackManager(context).inspect(requireNotNull(release).spec)
        assertEquals("Core rejected the installed official runtime pack", RuntimePackState.Ready, inspection.state)
        assertNotNull(inspection.installation)
    }

    @Test
    fun nativeRuntimeExecutesConfiguredVersionProbe() {
        requirePack()
        val result = runNative(arguments("versionArguments"))
        assertTrue("Unexpected native runtime version output: ${result.output}",
            result.output.contains(expectedVersionText))
    }

    @Test
    fun nativeRuntimeProcessCanBeStoppedAndRestarted() {
        requirePack()
        assumeTrue("This runtime lifecycle uses a dedicated adapter", args.getString(ARG_SCENARIO) !in setOf(NGINX_SCENARIO, VALKEY_SCENARIO, GO_SCENARIO))
        val child = startNative(arguments("lifecycleArguments"), recordPid = resourcePidFileName.isNotBlank())
        try {
            // Span more than two 5-second ADB resource sampling intervals so at least two live PSS/CPU samples land regardless of phase.
            Thread.sleep(5_500)
            assertTrue("Native runtime child exited before the midpoint stop check", child.isAlive)
            Thread.sleep(6_000)
            assertTrue("Native runtime child exited before the stop check", child.isAlive)
        } finally {
            stop(child)
            File(context.cacheDir, resourcePidFileName).delete()
        }
        val restarted = runNative(arguments("versionArguments"))
        assertTrue("Runtime pack did not execute after child restart",
            restarted.output.contains(expectedVersionText))
        assertTrue("Runtime package disappeared after child restart", packageInfo(runtimePackage).applicationInfo?.enabled == true)
    }

    @Test
    fun nativeRuntimeCanReadAndWriteCorePrivateFilesystem() {
        requirePack()
        assumeTrue("This runtime filesystem uses a dedicated adapter", args.getString(ARG_SCENARIO) !in setOf(NGINX_SCENARIO, VALKEY_SCENARIO, GO_SCENARIO))
        val fixture = File(context.filesDir, "runtime-device-filesystem-${System.nanoTime()}.txt")
        try {
            fixture.writeText("created-by-linkora-core")
            val readArgs = arguments("filesystemReadArguments", fixture)
            assertEquals("created-by-linkora-core", runNative(readArgs).output.trim())

            val writeArgs = arguments("filesystemWriteArguments", fixture)
            runNative(writeArgs)
            assertEquals("${args.getString(ARG_FILESYSTEM_EXPECTED)}", fixture.readText())
        } finally {
            fixture.delete()
        }
    }

    @Test
    fun nativeRuntimeDataPersistsAcrossChildProcessRestarts() {
        requirePack()
        assumeTrue("This runtime persistence uses a dedicated adapter", args.getString(ARG_SCENARIO) !in setOf(NGINX_SCENARIO, VALKEY_SCENARIO, GO_SCENARIO))
        val fixture = File(context.filesDir, "runtime-device-persistence-${System.nanoTime()}.txt")
        try {
            runNative(arguments("filesystemWriteArguments", fixture))
            assertTrue("Native runtime did not create its host-owned fixture", fixture.isFile)
            val readAfterExit = runNative(arguments("filesystemReadArguments", fixture))
            assertEquals(args.getString(ARG_FILESYSTEM_EXPECTED), readAfterExit.output.trim())
        } finally {
            fixture.delete()
        }
    }

    @Test
    fun sqliteCliBatchSupportsCrudTransactionsAndErrors() {
        requirePack()
        assumeTrue("SQLite CLI profile is not selected", args.getString(ARG_SCENARIO) == SQLITE_SCENARIO)
        val database = File(context.filesDir, "sqlite-device-batch-${System.nanoTime()}.db")
        val sentinel = File(context.cacheDir, "sqlite-safe-mode-sentinel-${System.nanoTime()}")
        try {
            val result = runNative(arguments("sqliteBatchArguments", database))
            val lines = result.output.trim().lines().map(String::trim).filter(String::isNotEmpty)
            assertEquals(args.getString(ARG_SQLITE_BATCH_EXPECTED), lines.lastOrNull())

            val features = runNative(
                listOf(
                    "-safe", "-batch", "-bail", "-list", "-noheader", ":memory:",
                    "CREATE VIRTUAL TABLE docs USING fts5(body); " +
                        "INSERT INTO docs(body) VALUES ('linkora sqlite runtime'); " +
                        "CREATE VIRTUAL TABLE boxes USING rtree(id, minX, maxX, minY, maxY); " +
                        "INSERT INTO boxes VALUES (1, 0.0, 10.0, 0.0, 10.0); " +
                        "SELECT (SELECT COUNT(*) FROM docs WHERE docs MATCH 'sqlite') || ':' || " +
                        "(SELECT COUNT(*) FROM boxes WHERE maxX >= 5.0) || ':' || " +
                        "CAST(sqrt(81) AS INTEGER) || ':' || " +
                        "(SELECT COUNT(*) >= 1 FROM dbstat);",
                ),
            )
            assertEquals("1:1:9:1", features.output.trim())

            val loadExtFailure = runNative(
                listOf("-batch", "-bail", "-list", "-noheader", ":memory:", "SELECT load_extension('nonexistent');"),
                expectedExitCode = 1,
            )
            assertTrue(
                "SQLite unexpectedly allowed load_extension: ${loadExtFailure.output}",
                loadExtFailure.output.contains("no such function: load_extension", ignoreCase = true),
            )

            val interactive = runNative(
                listOf("-safe", "-interactive", "-list", "-noheader", database.absolutePath),
                stdinInput = "SELECT 'interactive-ok:' || value FROM records WHERE id = 1;\n.quit\n",
            )
            assertTrue(
                "SQLite interactive SQL did not return expected row: ${interactive.output}",
                interactive.output.contains("interactive-ok:after"),
            )

            val safeMode = runNative(
                listOf("-safe", "-batch", database.absolutePath),
                expectedExitCode = null,
                stdinInput = ".shell touch ${shellQuote(sentinel.absolutePath)}\n.quit\n",
            )
            assertFalse("SQLite -safe mode allowed .shell execution", sentinel.exists())
            assertTrue(
                "SQLite -safe mode did not emit a safe-mode refusal: ${safeMode.output}",
                safeMode.output.contains("safe", ignoreCase = true),
            )

            val failure = runNative(
                arguments("sqliteInvalidSqlArguments", database),
                expectedExitCode = args.getString(ARG_SQLITE_FAILURE_EXIT)?.toIntOrNull() ?: 1,
            )
            assertTrue("SQLite invalid SQL did not provide an error message", failure.output.isNotBlank())
        } finally {
            sentinel.delete()
            deleteSqliteDatabase(database)
        }
    }

    @Test
    fun sqliteCliDatabasePersistsAcrossProcessRestarts() {
        requirePack()
        assumeTrue("SQLite CLI profile is not selected", args.getString(ARG_SCENARIO) == SQLITE_SCENARIO)
        val database = File(context.filesDir, "sqlite-device-persistence-${System.nanoTime()}.db")
        try {
            runNative(arguments("sqliteBatchArguments", database))
            val result = runNative(arguments("sqliteReadDatabaseArguments", database))
            assertEquals(args.getString(ARG_SQLITE_BATCH_EXPECTED), result.output.trim())
        } finally {
            deleteSqliteDatabase(database)
        }
    }

    @Test
    fun pythonRuntimeImportsStandardLibraryAndRunsSubprocess() {
        requirePack()
        assumeTrue("Python runtime adapter is not selected", args.getString(ARG_SCENARIO) == PYTHON_SCENARIO)
        val imports = runNative(arguments("pythonImportArguments"))
        assertTrue("Python stdlib imports failed: ${imports.output}", imports.output.contains("python-standard-library-ok"))
        val subprocess = runNative(arguments("pythonSubprocessArguments"))
        assertTrue("Python subprocess execution failed: ${subprocess.output}", subprocess.output.contains("python-child-ok"))
    }

    @Test
    fun pythonRuntimeCreatesAndRunsVirtualEnvironment() {
        requirePack()
        assumeTrue("Python runtime adapter is not selected", args.getString(ARG_SCENARIO) == PYTHON_SCENARIO)
        val environment = File(context.cacheDir, "python-venv-test-${System.nanoTime()}")
        try {
            val result = runNative(arguments("pythonVenvArguments", environment))
            assertEquals("Python venv interpreter did not report an active environment", "True", result.output.trim())
            val ensurepip = runNative(listOf("-m", "ensurepip", "--version"))
            assertTrue("CPython's bundled ensurepip is unavailable: ${ensurepip.output}",
                ensurepip.output.trim().startsWith("pip "))
            val pipEnvironment = pythonWebEnvironment()
            val pip = runNative(listOf("-m", "pip", "--version"), pythonVenv = pipEnvironment)
            assertTrue("ensurepip did not bootstrap pip into the venv: ${pip.output}",
                pip.output.trim().startsWith("pip "))
        } finally {
            deleteTestDirectory(environment)
        }
    }

    @Test
    fun bunRuntimeExecutesJavaScriptAndTypeScript() {
        requirePack()
        assumeTrue("Bun runtime adapter is not selected", args.getString(ARG_SCENARIO) == BUN_SCENARIO)
        val expectedJavaScript = args.getString(ARG_BUN_JAVASCRIPT_EXPECTED).orEmpty()
        val expectedTypeScript = args.getString(ARG_BUN_TYPESCRIPT_EXPECTED).orEmpty()
        assertTrue("Bun JavaScript output expectation is missing", expectedJavaScript.isNotBlank())
        assertTrue("Bun TypeScript output expectation is missing", expectedTypeScript.isNotBlank())
        val javascript = runNative(arguments("bunJavaScriptArguments"))
        assertTrue(
            "Bun JavaScript execution failed: ${javascript.output}",
            javascript.output.contains(expectedJavaScript),
        )
        val typescript = runNative(arguments("bunTypeScriptArguments"))
        assertTrue(
            "Bun TypeScript execution failed: ${typescript.output}",
            typescript.output.contains(expectedTypeScript),
        )
    }

    @Test
    fun nativeRuntimeCanServeConfiguredLoopbackEndpoint() {
        requirePack()
        assumeTrue("This runtime networking uses a dedicated adapter", args.getString(ARG_SCENARIO) !in setOf(NGINX_SCENARIO, VALKEY_SCENARIO, GO_SCENARIO))
        val expectedBody = args.getString(ARG_NETWORK_BODY).orEmpty()
        assumeTrue("No native runtime network scenario was configured", expectedBody.isNotBlank())

        val documentRoot = File(context.cacheDir, "runtime-device-web-${System.nanoTime()}").apply {
            check(mkdirs() || isDirectory)
        }
        val documentName = args.getString(ARG_NETWORK_DOCUMENT_FILE).orEmpty().ifBlank { "index.php" }
        assertTrue("Network document name must be a single safe filename",
            documentName.matches(Regex("[A-Za-z0-9_.-]+")) && documentName !in setOf(".", ".."))
        val documentContent = if (args.getString(ARG_SCENARIO) in setOf(PYTHON_SCENARIO, BUN_SCENARIO)) {
            expectedBody
        } else {
            "<?php echo '$expectedBody';"
        }
        File(documentRoot, documentName).writeText(documentContent)
        val port = ServerSocket(0).use { it.localPort }
        val command = arguments("networkArguments").map { value ->
            value.replace("{port}", port.toString())
                .replace("{docroot}", documentRoot.absolutePath)
                .replace("{body}", expectedBody)
        }
        val child = startNative(command, recordPid = true)
        try {
            val endpoint = URL("http://127.0.0.1:$port/")
            val response = awaitHttpResponse(endpoint, "GET", null)
            assertEquals(200, response.statusCode)
            assertEquals(expectedBody, response.body)
            Thread.sleep(3_000)
        } finally {
            stop(child)
            File(context.cacheDir, resourcePidFileName).delete()
            documentRoot.deleteRecursively()
        }
        if (args.getString(ARG_SCENARIO) == PYTHON_SCENARIO) {
            assertPythonFrameworkHttpSmoke("flask")
            assertPythonFrameworkHttpSmoke("fastapi")
        }
    }

    @Test
    fun corePhpServiceStartsApprovedRuntimePack() {
        requirePack()
        assumeTrue("This profile has no Core PHP service scenario",
            args.getString(ARG_CORE_EXECUTION_ADAPTER) == PHP_SERVICE_ADAPTER)

        val release = RuntimePackCatalog.release(runtimeId)
        assumeTrue("No Core release catalog entry exists for $runtimeId", release != null)
        val inspection = RuntimePackManager(context).inspect(requireNotNull(release).spec)
        assumeTrue(
            "Core execution requires the exact installed APK approved by RuntimePackCatalog (${inspection.state}: ${inspection.message})",
            inspection.state == RuntimePackState.Ready,
        )
        val installation = requireNotNull(inspection.installation)
        assertEquals(expectedNativeSha256, installation.executable.sha256())

        assumeTrue("PHP is already requested by the user", !PhpRuntimeService.wasRequested(context))
        assumeTrue("PHP service is not idle", PhpRuntimeStatus.state.value.phase == PhpRuntimePhase.Idle)
        assumeTrue("Node runtime is active; refusing to interrupt it", !NodeRuntimeStatus.state.value.isRunning && !NodeRuntimeStatus.state.value.isBusy)
        assumeTrue("A tunnel is active; refusing to interrupt it", TunnelConnectorStatus.state.value == TunnelConnectorState.Stopped)

        val portAvailable = runCatching {
            ServerSocket().use { socket ->
                socket.reuseAddress = true
                socket.bind(InetSocketAddress("127.0.0.1", ProjectWorkspaceManager.LOCAL_PORT))
            }
            true
        }.getOrDefault(false)
        assumeTrue(
            "The Core PHP server port is already in use",
            portAvailable,
        )

        val workspacePreferences = context.getSharedPreferences("project_workspace", android.content.Context.MODE_PRIVATE)
        val previousPreferences = workspacePreferences.all
        val panelSource = File(context.filesDir, "panel-projects/php")
        val projectId = MessageDigest.getInstance("SHA-256")
            .digest("linkora-panel-php".toByteArray())
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
            .take(24)
        val runtimeProject = File(context.filesDir, "php/projects/$projectId")
        assumeTrue("A PHP panel project already exists; refusing to overwrite it", !panelSource.exists())
        assumeTrue("A PHP runtime workspace already exists; refusing to overwrite it", !runtimeProject.exists())

        val expectedBody = "Linkora Core PHP runtime device check"
        var serviceStartRequested = false
        try {
            check(workspacePreferences.edit().clear().putString("active_project_kind", ProjectKind.Php.id).commit())
            val manager = ProjectWorkspaceManager(context)
            manager.writePanelProjectFile(
                ProjectKind.Php,
                "index.php",
                "<?php echo '$expectedBody';".toByteArray(),
                resetProject = true,
            )
            manager.finalizePanelProject(ProjectKind.Php)

            PhpRuntimeService.start(context)
            serviceStartRequested = true
            val runningState = awaitPhpState(setOf(PhpRuntimePhase.Running, PhpRuntimePhase.Error), 30)
            assertEquals("Core PHP service failed: ${runningState.message}; ${runningState.logs.joinToString(" | ")}",
                PhpRuntimePhase.Running, runningState.phase)
            assertTrue("Core did not report resolving the approved runtime pack",
                runningState.logs.any { it.contains("verified PHP Runtime Pack") })
            recordRuntimeChildPid()

            val connection = URL(ProjectWorkspaceManager.LOCAL_URL).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 5_000
                connection.readTimeout = 5_000
                assertEquals(200, connection.responseCode)
                assertEquals(expectedBody, connection.inputStream.bufferedReader().use { it.readText() }.trim())
            } finally {
                connection.disconnect()
            }
        } finally {
            if (serviceStartRequested) {
                runCatching { PhpRuntimeService.stop(context) }
                awaitPhpState(setOf(PhpRuntimePhase.Idle, PhpRuntimePhase.Error), 15)
            }
            File(context.cacheDir, resourcePidFileName).delete()
            restorePreferences(workspacePreferences, previousPreferences)
            if (PhpRuntimeStatus.state.value.phase == PhpRuntimePhase.Idle ||
                PhpRuntimeStatus.state.value.phase == PhpRuntimePhase.Error
            ) {
                panelSource.deleteRecursively()
                runtimeProject.deleteRecursively()
            }
        }
    }

    private data class CommandResult(val exitCode: Int, val output: String)
    private data class HttpResponse(val statusCode: Int, val body: String)

    private val runtimePackage get() = args.getString(ARG_PACKAGE).orEmpty()
    private val runtimeId get() = args.getString(ARG_ID).orEmpty()
    private val runtimeVersion get() = args.getString(ARG_VERSION).orEmpty()
    private val runtimeAbi get() = args.getString(ARG_ABI).orEmpty()
    private val executableName get() = args.getString(ARG_EXECUTABLE).orEmpty()
    private val expectedNativeSha256 get() = args.getString(ARG_NATIVE_SHA256).orEmpty()
    private val expectedVersionText get() = args.getString(ARG_VERSION_TEXT).orEmpty()
    private val nativeCommandTimeoutSeconds get() = args.getString(ARG_NATIVE_COMMAND_TIMEOUT)
        ?.toLongOrNull()?.coerceIn(30, 300) ?: 30L
    private val resourcePidFileName get() = args.getString(ARG_PID_FILE).orEmpty().substringAfterLast('/')

    private fun requirePack() {
        assumeTrue("Code-free pack adapter is not selected", args.getString(ARG_MODEL) == MODEL_PACK)
        assertTrue("runtime-package is required", runtimePackage.isNotBlank())
        assertTrue("runtime-id is required", runtimeId.isNotBlank())
        assertTrue("runtime executable is required", executableName.isNotBlank())
    }

    private fun expectedProtocol(): Int = args.getString(ARG_PROTOCOL)?.toIntOrNull() ?: 1

    private fun executable(): File {
        val application = requireNotNull(packageInfo(runtimePackage).applicationInfo)
        return File(requireNotNull(application.nativeLibraryDir), executableName)
    }

    private fun arguments(name: String, fixture: File? = null): List<String> {
        val raw = args.getString("runtime-$name").orEmpty()
        assertTrue("runtime-$name is required", raw.isNotBlank())
        val decoded = android.util.Base64.decode(raw, android.util.Base64.DEFAULT)
        val json = org.json.JSONArray(String(decoded, Charsets.UTF_8))
        return (0 until json.length()).map { index ->
            val value = json.getString(index)
            if (fixture == null) value else value.replace("{fixture}", fixture.absolutePath)
        }
    }

    private fun runNative(
        commandArguments: List<String>,
        expectedExitCode: Int? = 0,
        timeoutSeconds: Long? = null,
        pythonVenv: File? = null,
        stdinInput: String? = null,
    ): CommandResult {
        val output = File(context.cacheDir, "runtime-device-command-${System.nanoTime()}.log")
        val process = startNative(commandArguments, output, pythonVenv = pythonVenv)
        val commandTimeout = timeoutSeconds ?: nativeCommandTimeoutSeconds
        try {
            if (stdinInput != null) {
                process.outputStream.bufferedWriter(Charsets.UTF_8).use { writer ->
                    writer.write(stdinInput)
                    writer.flush()
                }
            }
            assertTrue(
                "Native runtime command timed out after ${commandTimeout}s: ${commandArguments.firstOrNull()}; output: ${output.take(MAX_OUTPUT_BYTES)}",
                process.waitFor(commandTimeout, TimeUnit.SECONDS),
            )
            val text = output.take(MAX_OUTPUT_BYTES)
            if (expectedExitCode != null) {
                assertEquals("Unexpected native runtime exit status: $text", expectedExitCode, process.exitValue())
            }
            return CommandResult(process.exitValue(), text)
        } finally {
            if (process.isAlive) stop(process)
            output.delete()
        }
    }

    private fun startNative(
        commandArguments: List<String>,
        output: File? = null,
        recordPid: Boolean = false,
        pythonVenv: File? = null,
    ): Process {
        val log = output ?: File(context.cacheDir, "runtime-device-child-${System.nanoTime()}.log")
        val nativeExecutable = pythonVenv?.let { File(it, "bin/python") } ?: executable()
        val nativeCommand = listOf(nativeExecutable.absolutePath) + commandArguments
        val processBuilder = if (recordPid) {
            val marker = File(context.cacheDir, resourcePidFileName)
            val dollar = '$'
            val command = "echo $dollar$dollar > ${shellQuote(marker.absolutePath)}; exec " +
                nativeCommand.joinToString(" ", transform = ::shellQuote)
            ProcessBuilder("/system/bin/sh", "-c", command)
        } else {
            ProcessBuilder(nativeCommand)
        }
        val builder = processBuilder
            .directory(context.cacheDir)
            .redirectErrorStream(true)
            .redirectOutput(log)
        if (args.getString(ARG_SCENARIO) == PYTHON_SCENARIO) {
            configurePythonEnvironment(builder.environment(), pythonVenv != null)
        }
        val process = builder.start()
        return process
    }

    private fun configurePythonEnvironment(environment: MutableMap<String, String>, inVenv: Boolean) {
        val pythonHome = pythonHomeDirectory()
        val nativeDirectory = File(requireNotNull(packageInfo(runtimePackage).applicationInfo).nativeLibraryDir)
        val existingLibraryPath = environment["LD_LIBRARY_PATH"].orEmpty()
        environment["LD_LIBRARY_PATH"] = listOf(nativeDirectory.absolutePath, existingLibraryPath)
            .filter(String::isNotBlank).joinToString(File.pathSeparator)
        if (inVenv) environment.remove("PYTHONHOME") else environment["PYTHONHOME"] = pythonHome.absolutePath
        environment["PYTHONPATH"] = nativeDirectory.absolutePath
        environment["PYTHONNOUSERSITE"] = "1"
        environment["PYTHONDONTWRITEBYTECODE"] = "1"
        environment["OPENSSL_MODULES"] = File(pythonHome, "lib/ossl-modules").absolutePath
        environment["PIP_NO_INDEX"] = "1"
        environment["PIP_DISABLE_PIP_VERSION_CHECK"] = "1"
        environment["PIP_CONFIG_FILE"] = "/dev/null"
    }

    private fun pythonWebEnvironment(): File {
        synchronized(PYTHON_HOME_LOCK) {
            pythonWebVenv?.let { if (it.isDirectory) return it }
            val ensurepip = runNative(listOf("-m", "ensurepip", "--version"))
            assertTrue("CPython's ensurepip module is missing: ${ensurepip.output}",
                ensurepip.output.trim().startsWith("pip "))

            val venv = File(context.cacheDir, "python-web-test-venv-${System.nanoTime()}")
            try {
                val createVenv = runNative(
                    listOf(
                        "-c",
                        "import os,sys,venv; os.environ.pop('PYTHONHOME', None); venv.EnvBuilder(with_pip=True).create(sys.argv[1])",
                        venv.absolutePath,
                    ),
                    timeoutSeconds = 120,
                )
                assertTrue("Python ensurepip venv creation failed: ${createVenv.output}", venv.isDirectory)
                val pip = runNative(listOf("-m", "pip", "--version"), pythonVenv = venv)
                assertTrue("ensurepip did not bootstrap pip in its venv: ${pip.output}",
                    pip.output.trim().startsWith("pip "))

                val wheelhouse = pythonTestWheelhouse()
                val requirements = File(wheelhouse, "requirements.txt")
                val installed = runNative(
                    listOf(
                        "-m", "pip", "install", "--no-index", "--only-binary=:all:",
                        "--disable-pip-version-check", "--no-warn-script-location", "--no-compile",
                        "--find-links", wheelhouse.absolutePath, "--require-hashes", "-r", requirements.absolutePath,
                    ),
                    timeoutSeconds = 240,
                    pythonVenv = venv,
                )
                val expectedVersions = pythonExpectedVersions()
                val versionProbe = "import importlib.metadata,json; print(json.dumps({" +
                    expectedVersions.keys.joinToString(",") { key -> "${org.json.JSONObject.quote(key)}:importlib.metadata.version(${org.json.JSONObject.quote(key)})" } +
                    "},sort_keys=True))"
                val actual = org.json.JSONObject(
                    runNative(listOf("-c", versionProbe), pythonVenv = venv).output.trim(),
                )
                expectedVersions.forEach { (name, version) ->
                    assertEquals("Wrong installed test dependency version for $name. pip output: ${installed.output}",
                        version, actual.getString(name))
                }
                pythonWebVenv = venv
                return venv
            } catch (error: Throwable) {
                deleteTestDirectory(venv)
                throw error
            }
        }
    }

    private fun pythonExpectedVersions(): Map<String, String> {
        val manifest = pythonTestDependencyManifest()
        val wheels = manifest.getJSONArray("wheels")
        return (0 until wheels.length()).associate { index ->
            val item = wheels.getJSONObject(index)
            item.getString("distribution") to item.getString("version")
        }
    }

    private fun pythonTestDependencyManifest(): org.json.JSONObject =
        org.json.JSONObject(testContext.assets.open(PYTHON_TEST_DEPENDENCIES_ASSET).bufferedReader().use { it.readText() })
            .also { manifest ->
                assertEquals(1, manifest.getInt("schemaVersion"))
                assertEquals(runtimeVersion, manifest.getString("pythonVersion"))
            }

    private fun pythonTestWheelhouse(): File {
        synchronized(PYTHON_HOME_LOCK) {
            pythonTestWheelhouseDirectory?.let { if (it.isDirectory) return it }
            val manifest = pythonTestDependencyManifest()
            val wheels = manifest.getJSONArray("wheels")
            val directory = File(context.cacheDir, "python-test-wheelhouse-${System.nanoTime()}")
            check(directory.mkdirs()) { "Could not create the disposable Python test wheelhouse." }
            var totalBytes = 0L
            val requirements = StringBuilder()
            try {
                val filenames = mutableSetOf<String>()
                for (index in 0 until wheels.length()) {
                    val item = wheels.getJSONObject(index)
                    val filename = item.getString("filename")
                    check(filename.matches(Regex("[A-Za-z0-9_.+-]+\\.whl")) && filenames.add(filename)) {
                        "Unsafe or duplicate wheel filename in the Python test dependency lock."
                    }
                    val expectedHash = item.getString("sha256")
                    check(expectedHash.matches(Regex("[a-f0-9]{64}"))) { "Invalid wheel hash in Python test lock." }
                    val target = File(directory, filename)
                    testContext.assets.open("python-wheelhouse/$filename").use { input ->
                        FileOutputStream(target).use { output -> input.copyTo(output) }
                    }
                    totalBytes += target.length()
                    check(totalBytes <= manifest.getLong("maxWheelhouseBytes")) {
                        "Embedded Python test wheelhouse exceeds its configured limit."
                    }
                    assertEquals("Embedded Python test wheel integrity mismatch: $filename", expectedHash, target.sha256())
                    requirements.append(item.getString("distribution"))
                        .append("==").append(item.getString("version"))
                        .append(" --hash=sha256:").append(expectedHash).append('\n')
                }
                val requirementsFile = File(directory, "requirements.txt")
                testContext.assets.open("python-wheelhouse/requirements.txt").bufferedReader().use { embedded ->
                    val actual = embedded.readText()
                    assertEquals("Embedded Python requirements do not match the hash-pinned manifest.",
                        requirements.toString(), actual)
                    requirementsFile.writeText(actual)
                }
                pythonTestWheelhouseDirectory = directory
                return directory
            } catch (error: Throwable) {
                deleteTestDirectory(directory)
                throw error
            }
        }
    }

    private fun assertPythonFrameworkHttpSmoke(framework: String) {
        val environment = pythonWebEnvironment()
        val manifest = pythonTestDependencyManifest()
        val frameworks = manifest.getJSONObject("frameworks")
        val frameworkConfig = frameworks.getJSONObject(framework)
        val scriptAsset = frameworkConfig.getString("appAsset")
        assertTrue("Unexpected Python smoke app asset path", scriptAsset.matches(Regex("python-smoke/[A-Za-z0-9_.-]+\\.py")))
        val script = File(context.cacheDir, "python-${framework}-smoke-${System.nanoTime()}.py")
        testContext.assets.open(scriptAsset).use { input ->
            FileOutputStream(script).use { output -> input.copyTo(output) }
        }
        val port = ServerSocket(0).use { it.localPort }
        val child = startNative(listOf(script.absolutePath, port.toString()), recordPid = true, pythonVenv = environment)
        try {
            val root = URL("http://127.0.0.1:$port")
            val health = awaitHttpResponse(URL("$root/health"), "GET", null)
            assertEquals("$framework health endpoint status", 200, health.statusCode)
            val healthJson = org.json.JSONObject(health.body)
            assertEquals(framework, healthJson.getString("framework"))
            assertEquals(frameworkConfig.getString("version"), healthJson.getString("version"))

            val echoed = awaitHttpResponse(
                URL("$root/echo"), "POST", "{\"message\":\"linkora-python-smoke-ok\"}",
            )
            assertEquals("$framework POST endpoint status", 200, echoed.statusCode)
            assertEquals("linkora-python-smoke-ok", org.json.JSONObject(echoed.body).getString("message"))
            assertTrue("$framework server exited before completing HTTP checks", child.isAlive)
        } finally {
            stop(child)
            File(context.cacheDir, resourcePidFileName).delete()
            script.delete()
        }
    }

    private fun nativeLibraryHashes(): Map<String, String> {
        val encoded = args.getString(ARG_NATIVE_LIBRARY_HASHES).orEmpty()
        if (encoded.isBlank()) return emptyMap()
        val decoded = android.util.Base64.decode(encoded, android.util.Base64.DEFAULT)
        val json = org.json.JSONObject(String(decoded, Charsets.UTF_8))
        return json.keys().asSequence().associateWith { key -> json.getString(key) }
    }

    private fun pythonHomeDirectory(): File {
        synchronized(PYTHON_HOME_LOCK) {
            pythonRuntimeHome?.let { return it }
            val assetName = args.getString(ARG_ASSET_NAME).orEmpty()
            val expectedHash = args.getString(ARG_ASSET_SHA256).orEmpty()
            assertTrue("Python runtime asset name is missing", assetName.isNotBlank())
            assertTrue("Python runtime asset SHA-256 is missing", expectedHash.matches(Regex("[a-f0-9]{64}")))

            val root = File.createTempFile("linkora-python-home-", "", context.cacheDir)
            check(root.delete() && root.mkdirs()) { "Could not create a disposable Python runtime home." }
            try {
                val packageContext = context.createPackageContext(runtimePackage, android.content.Context.CONTEXT_IGNORE_SECURITY)
                val archiveFile = File(root, "python-runtime.zip")
                packageContext.assets.open(assetName).use { input ->
                    FileOutputStream(archiveFile).use { output -> input.copyTo(output) }
                }
                assertEquals("Installed Python stdlib asset failed its APK-derived integrity check", expectedHash, archiveFile.sha256())
                val libraryRoot = File(root, "lib")
                check(libraryRoot.mkdirs())
                var expandedBytes = 0L
                ZipInputStream(archiveFile.inputStream().buffered()).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        val parts = entry.name.split('/')
                        check(!entry.name.startsWith('/') && '\\' !in entry.name &&
                            parts.none { it.isEmpty() || it == "." || it == ".." }) {
                            "Unsafe path in Python runtime asset: ${entry.name}"
                        }
                        val destination = File(libraryRoot, entry.name).canonicalFile
                        check(destination.path.startsWith(libraryRoot.canonicalPath + File.separator)) {
                            "Python runtime asset path escaped its private cache directory."
                        }
                        if (entry.isDirectory) {
                            check(destination.mkdirs() || destination.isDirectory)
                        } else {
                            check(destination.parentFile?.mkdirs() == true || destination.parentFile?.isDirectory == true)
                            FileOutputStream(destination).use { output ->
                                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                                while (true) {
                                    val count = zip.read(buffer)
                                    if (count < 0) break
                                    expandedBytes += count
                                    check(expandedBytes <= MAX_PYTHON_ASSET_EXPANSION_BYTES) {
                                        "Python runtime asset exceeds the configured extraction limit."
                                    }
                                    output.write(buffer, 0, count)
                                }
                            }
                        }
                        zip.closeEntry()
                    }
                }
                archiveFile.delete()
                assertTrue("Python stdlib extraction is incomplete", File(libraryRoot, "python3.14/encodings/__init__.py").isFile)
                pythonRuntimeHome = root
                return root
            } catch (error: Throwable) {
                root.deleteRecursively()
                throw error
            }
        }
    }

    private fun shellQuote(value: String): String = "'${value.replace("'", "'\"'\"'")}'"

    private fun deleteSqliteDatabase(database: File) {
        listOf("", "-journal", "-wal", "-shm").forEach { suffix ->
            File(database.absolutePath + suffix).delete()
        }
    }

    private fun recordRuntimeChildPid() {
        val pid = AndroidProcess.myPid()
        val children = File("/proc/$pid/task/$pid/children").readText()
            .trim().split(Regex("\\s+")).mapNotNull(String::toIntOrNull)
        assertTrue("Core PHP service did not launch a runtime child process", children.isNotEmpty())
        File(context.cacheDir, resourcePidFileName).writeText(children.first().toString())
    }

    private fun awaitPhpState(phases: Set<PhpRuntimePhase>, timeoutSeconds: Long) =
        runCatching {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds)
            while (System.nanoTime() < deadline) {
                val state = PhpRuntimeStatus.state.value
                if (state.phase in phases) return@runCatching state
                Thread.sleep(250)
            }
            PhpRuntimeStatus.state.value
        }.getOrThrow().also { state ->
            assertTrue("PHP service did not reach $phases within ${timeoutSeconds}s", state.phase in phases)
        }

    private fun restorePreferences(
        preferences: android.content.SharedPreferences,
        values: Map<String, *>,
    ) {
        val editor = preferences.edit().clear()
        values.forEach { (key, value) ->
            when (value) {
                is Boolean -> editor.putBoolean(key, value)
                is Float -> editor.putFloat(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is String -> editor.putString(key, value)
                is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
            }
        }
        check(editor.commit()) { "Could not restore the original project preferences after Core runtime testing." }
    }

    private fun stop(process: Process) {
        process.destroy()
        if (!process.waitFor(2, TimeUnit.SECONDS)) process.destroyForcibly()
        assertTrue("Native runtime process did not stop", process.waitFor(10, TimeUnit.SECONDS))
    }

    private fun awaitHttpResponse(url: URL, method: String, requestBody: String?): HttpResponse {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(nativeCommandTimeoutSeconds)
        var lastError: Throwable? = null
        while (System.nanoTime() < deadline) {
            val connection = runCatching { url.openConnection() as HttpURLConnection }.getOrNull()
            if (connection != null) {
                try {
                    connection.connectTimeout = 500
                    connection.readTimeout = 1_000
                    connection.requestMethod = method
                    if (requestBody != null) {
                        connection.doOutput = true
                        connection.setRequestProperty("Content-Type", "application/json")
                        connection.outputStream.bufferedWriter().use { it.write(requestBody) }
                    }
                    val statusCode = connection.responseCode
                    val response = if (statusCode >= 400) connection.errorStream else connection.inputStream
                    return HttpResponse(statusCode, response?.bufferedReader()?.use { it.readText() }.orEmpty())
                } catch (error: Exception) {
                    lastError = error
                } finally {
                    connection.disconnect()
                }
            }
            Thread.sleep(250)
        }
        throw AssertionError("Runtime did not serve its configured loopback request: $method $url", lastError)
    }

    @Suppress("DEPRECATION")
    private fun packageInfo(packageName: String): PackageInfo {
        val flags = PackageManager.GET_META_DATA or PackageManager.GET_ACTIVITIES or
            PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS or PackageManager.GET_PROVIDERS
        return if (Build.VERSION.SDK_INT >= 33) {
            context.packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            context.packageManager.getPackageInfo(packageName, flags)
        }
    }

    private fun File.sha256(): String = inputStream().buffered().use { input ->
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun File.take(maxBytes: Int): String = inputStream().buffered().use { input ->
        val bytes = ByteArray(maxBytes)
        val count = input.read(bytes).coerceAtLeast(0)
        String(bytes, 0, count, Charsets.UTF_8)
    }

    private companion object {
        const val ARG_MODEL = "runtime-model"
        const val MODEL_PACK = "code_free_runtime_pack"
        const val ARG_PACKAGE = "runtime-package"
        const val ARG_ID = "runtime-id"
        const val ARG_PROTOCOL = "runtime-protocol"
        const val ARG_VERSION = "runtime-version"
        const val ARG_ABI = "runtime-abi"
        const val ARG_EXECUTABLE = "runtime-executable"
        const val ARG_NATIVE_SHA256 = "runtime-native-library-sha256"
        const val ARG_VERSION_TEXT = "runtime-expected-version-text"
        const val ARG_FILESYSTEM_EXPECTED = "runtime-filesystem-expected-text"
        const val ARG_NETWORK_BODY = "runtime-network-body"
        const val ARG_PID_FILE = "runtime-resource-process-pid-file"
        const val ARG_CORE_EXECUTION_ADAPTER = "runtime-core-execution-adapter"
        const val ARG_SCENARIO = "runtime-test-scenario"
        const val ARG_SQLITE_BATCH_EXPECTED = "runtime-sqlite-expected-batch-text"
        const val ARG_SQLITE_FAILURE_EXIT = "runtime-sqlite-expected-failure-exit-code"
        const val ARG_ASSET_NAME = "runtime-asset-name"
        const val ARG_ASSET_SHA256 = "runtime-asset-sha256"
        const val ARG_NATIVE_LIBRARY_HASHES = "runtime-native-library-hashes-base64"
        const val ARG_NETWORK_DOCUMENT_FILE = "runtime-network-document-file"
        const val ARG_NATIVE_COMMAND_TIMEOUT = "runtime-native-command-timeout-seconds"
        const val ARG_BUN_JAVASCRIPT_EXPECTED = "runtime-bun-javascript-expected-text"
        const val ARG_BUN_TYPESCRIPT_EXPECTED = "runtime-bun-typescript-expected-text"
        const val PYTHON_TEST_DEPENDENCIES_ASSET = "python-runtime-test-dependencies.json"
        const val SQLITE_SCENARIO = "sqlite-cli"
        const val PYTHON_SCENARIO = "python-cli"
        const val NGINX_SCENARIO = "nginx-cli"
        const val VALKEY_SCENARIO = "valkey-server"
        const val GO_SCENARIO = "go-http"
        const val BUN_SCENARIO = "bun-cli"
        const val PHP_SERVICE_ADAPTER = "php-runtime-service"
        const val MAX_OUTPUT_BYTES = 64 * 1024
        const val MAX_PYTHON_ASSET_EXPANSION_BYTES = 512L * 1024 * 1024
        val PYTHON_HOME_LOCK = Any()
        var pythonRuntimeHome: File? = null
        var pythonWebVenv: File? = null
        var pythonTestWheelhouseDirectory: File? = null

        private fun deleteTestDirectory(directory: File) {
            if (!directory.exists() && !Files.isSymbolicLink(directory.toPath())) return
            val cacheDirectory = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
            check(directory.absoluteFile.parentFile?.canonicalFile == cacheDirectory.canonicalFile) {
                "Refusing to delete test data outside the QA app cache."
            }
            Files.walkFileTree(directory.toPath(), object : SimpleFileVisitor<Path>() {
                override fun visitFile(
                    file: Path,
                    attributes: java.nio.file.attribute.BasicFileAttributes,
                ): FileVisitResult {
                    Files.delete(file)
                    return FileVisitResult.CONTINUE
                }

                override fun postVisitDirectory(directory: Path, error: java.io.IOException?): FileVisitResult {
                    if (error != null) throw error
                    Files.delete(directory)
                    return FileVisitResult.CONTINUE
                }
            })
        }

        @AfterClass
        @JvmStatic
        fun removeDisposablePythonHome() {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            synchronized(PYTHON_HOME_LOCK) {
                val directory = pythonRuntimeHome
                if (directory != null && directory.parentFile?.canonicalFile == context.cacheDir.canonicalFile) {
                    deleteTestDirectory(directory)
                }
                pythonRuntimeHome = null
                pythonWebVenv?.let { venv ->
                    if (venv.parentFile?.canonicalFile == context.cacheDir.canonicalFile) deleteTestDirectory(venv)
                }
                pythonWebVenv = null
                pythonTestWheelhouseDirectory?.let { wheelhouse ->
                    if (wheelhouse.parentFile?.canonicalFile == context.cacheDir.canonicalFile) deleteTestDirectory(wheelhouse)
                }
                pythonTestWheelhouseDirectory = null
            }
        }
    }
}
