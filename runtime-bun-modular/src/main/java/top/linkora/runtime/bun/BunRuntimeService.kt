package top.linkora.runtime.bun

import top.linkora.runtime.sdk.InvokeResult
import top.linkora.runtime.sdk.LinkoraRuntimeService
import top.linkora.runtime.sdk.StartSpec
import java.io.File

/**
 * Bun 1.4.5 Generic Runtime (v3) built purely on `:runtime-sdk` — requires zero
 * Bun-specific code in Linkora Core.
 */
class BunRuntimeService : LinkoraRuntimeService() {

    private fun bunBinary(): File = File(applicationInfo.nativeLibraryDir, "libbun_runtime.so")

    override fun processCmdlineMarker(): String = "libbun_runtime.so"

    override fun onStart(spec: StartSpec, workDir: File): Process {
        val bun = bunBinary()
        require(bun.isFile) { "Bun executable missing at ${bun.absolutePath}" }

        val entryName = spec.settings["entry"]?.trim()?.takeIf(String::isNotBlank)
            ?: spec.entry
            ?: "server.ts"
        val entryFile = File(workDir, entryName)
        if (!entryFile.isFile) {
            entryFile.parentFile?.mkdirs()
            entryFile.writeText(DEFAULT_STARTER_TS)
        }

        val hot = spec.settings["hotReload"].equals("true", ignoreCase = true)
        val mode = spec.settings["mode"]?.takeIf(String::isNotBlank) ?: "production"
        val port = (spec.port ?: 18080).toString()

        val cmd = buildList {
            add(bun.absolutePath)
            add("run")
            if (hot) add("--hot")
            add(entryFile.absolutePath)
        }

        val env = linkedMapOf<String, String>().apply {
            putAll(spec.env)
            put("HOST", spec.bindHost)
            put("PORT", port)
            put("NODE_ENV", mode)
            put("HOME", filesDir.absolutePath)
            put("TMPDIR", cacheDir.absolutePath)
            put("BUN_INSTALL_CACHE_DIR", File(cacheDir, "bun-cache").apply { mkdirs() }.absolutePath)
            parseExtraEnv(spec.settings["extraEnv"].orEmpty()).forEach { (k, v) -> put(k, v) }
        }

        return ProcessBuilder(cmd)
            .directory(workDir)
            .apply { environment().putAll(env) }
            .redirectErrorStream(true)
            .start()
    }

    override fun onInvoke(action: String, args: Map<String, String>, workDir: File): InvokeResult {
        val bun = bunBinary()
        return when (action) {
            "bunVersion" -> {
                val proc = ProcessBuilder(bun.absolutePath, "--version")
                    .directory(workDir)
                    .redirectErrorStream(true)
                    .start()
                val out = proc.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }.trim()
                val code = proc.waitFor()
                if (code == 0) {
                    InvokeResult.success(message = "Bun $out", output = out)
                } else {
                    InvokeResult.failure(message = "bun --version failed (exit $code)", output = out)
                }
            }
            "bunInstall" -> runLongTask("bun install") {
                exec(
                    workDir,
                    bun.absolutePath,
                    "install",
                    env = mapOf(
                        "HOME" to filesDir.absolutePath,
                        "TMPDIR" to cacheDir.absolutePath,
                    ),
                )
            }
            else -> InvokeResult.unsupported(action)
        }
    }

    private fun parseExtraEnv(raw: String): Map<String, String> {
        val out = linkedMapOf<String, String>()
        raw.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) return@forEach
            val eq = trimmed.indexOf('=')
            if (eq > 0) {
                val k = trimmed.substring(0, eq).trim()
                val v = trimmed.substring(eq + 1).trim()
                if (k.isNotEmpty()) out[k] = v
            }
        }
        return out
    }

    companion object {
        private val DEFAULT_STARTER_TS = """
            const host = process.env.HOST || "127.0.0.1";
            const port = Number(process.env.PORT || "18080");
            const mode = process.env.NODE_ENV || "production";
            const startedAt = Date.now();

            const server = Bun.serve({
              hostname: host,
              port,
              fetch(req) {
                const url = new URL(req.url);
                return Response.json({
                  ok: true,
                  runtime: "bun",
                  version: Bun.version,
                  mode,
                  path: url.pathname,
                  uptimeSeconds: Math.floor((Date.now() - startedAt) / 1000),
                  poweredBy: "Linkora Modular Platform (v3 Generic Runtime SDK)",
                });
              },
            });

            console.log(`Bun ${'$'}{Bun.version} listening on http://${'$'}{server.hostname}:${'$'}{server.port} (${'$'}{mode})`);
        """.trimIndent() + "\n"
    }
}
