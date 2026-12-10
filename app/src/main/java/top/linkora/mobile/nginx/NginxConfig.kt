package top.linkora.mobile.nginx

import android.content.Context
import java.io.File

enum class NginxMode(val wireValue: String, val label: String) {
    ReverseProxy("proxy", "Reverse proxy"),
    StaticSite("static", "Static site");

    companion object {
        fun fromWire(raw: String?): NginxMode =
            entries.firstOrNull { it.wireValue.equals(raw, ignoreCase = true) } ?: ReverseProxy
    }
}

data class NginxSettings(
    val mode: NginxMode = NginxMode.ReverseProxy,
    val listenPort: Int = DEFAULT_PORT,
    val lanAccess: Boolean = false,
    val upstreamHost: String = "127.0.0.1",
    val upstreamPort: Int = 8787,
    val useCustomConfig: Boolean = false,
) {
    val bindHost: String
        get() = if (lanAccess) "0.0.0.0" else "127.0.0.1"

    val endpoint: String
        get() = "${if (lanAccess) "0.0.0.0" else "127.0.0.1"}:$listenPort"

    val upstreamUrl: String
        get() = "http://$upstreamHost:$upstreamPort"

    companion object {
        const val DEFAULT_PORT = 8080
        const val MIN_PORT = 1024
        const val MAX_PORT = 65535
    }
}

object NginxConfigStore {
    private const val PREFS = "linkora_nginx_prefs"
    private const val KEY_MODE = "mode"
    private const val KEY_PORT = "port"
    private const val KEY_LAN = "lan_access"
    private const val KEY_UPSTREAM_HOST = "upstream_host"
    private const val KEY_UPSTREAM_PORT = "upstream_port"
    private const val KEY_CUSTOM = "use_custom_config"

    fun rootDir(context: Context): File = File(context.applicationContext.filesDir, "nginx")
    fun confDir(context: Context): File = File(rootDir(context), "conf")
    fun logsDir(context: Context): File = File(rootDir(context), "logs")
    fun tempDir(context: Context): File = File(rootDir(context), "temp")
    fun htmlDir(context: Context): File = File(rootDir(context), "html")
    fun configFile(context: Context): File = File(confDir(context), "nginx.conf")
    fun pidFile(context: Context): File = File(logsDir(context), "nginx.pid")
    fun errorLogFile(context: Context): File = File(logsDir(context), "error.log")
    fun accessLogFile(context: Context): File = File(logsDir(context), "access.log")

    fun loadSettings(context: Context): NginxSettings {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return NginxSettings(
            mode = NginxMode.fromWire(prefs.getString(KEY_MODE, null)),
            listenPort = prefs.getInt(KEY_PORT, NginxSettings.DEFAULT_PORT)
                .coerceIn(NginxSettings.MIN_PORT, NginxSettings.MAX_PORT),
            lanAccess = prefs.getBoolean(KEY_LAN, false),
            upstreamHost = sanitizeHost(prefs.getString(KEY_UPSTREAM_HOST, "127.0.0.1")),
            upstreamPort = prefs.getInt(KEY_UPSTREAM_PORT, 8787)
                .coerceIn(NginxSettings.MIN_PORT, NginxSettings.MAX_PORT),
            useCustomConfig = prefs.getBoolean(KEY_CUSTOM, false),
        )
    }

    fun saveSettings(context: Context, settings: NginxSettings): NginxSettings {
        val normalized = settings.copy(
            listenPort = settings.listenPort.coerceIn(NginxSettings.MIN_PORT, NginxSettings.MAX_PORT),
            upstreamHost = sanitizeHost(settings.upstreamHost),
            upstreamPort = settings.upstreamPort.coerceIn(NginxSettings.MIN_PORT, NginxSettings.MAX_PORT),
        )
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_MODE, normalized.mode.wireValue)
            .putInt(KEY_PORT, normalized.listenPort)
            .putBoolean(KEY_LAN, normalized.lanAccess)
            .putString(KEY_UPSTREAM_HOST, normalized.upstreamHost)
            .putInt(KEY_UPSTREAM_PORT, normalized.upstreamPort)
            .putBoolean(KEY_CUSTOM, normalized.useCustomConfig)
            .apply()
        return normalized
    }

    fun ensureLayout(context: Context): File {
        val root = rootDir(context)
        listOf(
            root,
            confDir(context),
            logsDir(context),
            tempDir(context),
            File(tempDir(context), "body"),
            File(tempDir(context), "proxy"),
            htmlDir(context),
        ).forEach { dir ->
            check(dir.mkdirs() || dir.isDirectory) { "Could not create Nginx directory: ${dir.name}" }
        }
        val defaultIndex = File(htmlDir(context), "index.html")
        if (!defaultIndex.exists()) {
            defaultIndex.writeText(
                """<!doctype html>
<html lang="en">
<head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Linkora Nginx</title></head>
<body style="font-family:system-ui,sans-serif;max-width:640px;margin:48px auto;padding:0 16px;">
<h1>Nginx ${NginxBinary.VERSION} on Linkora</h1>
<p>Static root is active. Switch to Reverse Proxy mode to route traffic to your PHP, Node.js, or Static project.</p>
</body>
</html>
""",
            )
        }
        val healthFile = File(htmlDir(context), ".linkora-health")
        if (!healthFile.exists()) {
            healthFile.writeText("ok\n")
        }
        val conf = configFile(context)
        val settings = loadSettings(context)
        if (!conf.exists() || !settings.useCustomConfig) {
            conf.writeText(generateConfig(settings, root))
        }
        return conf
    }

    fun readConfigText(context: Context): String {
        val conf = ensureLayout(context)
        return conf.readText()
    }

    fun writeCustomConfig(context: Context, text: String) {
        require(text.isNotBlank()) { "nginx.conf cannot be empty." }
        require(text.length <= 65_536) { "nginx.conf exceeds 64 KB limit." }
        ensureLayout(context)
        configFile(context).writeText(text)
        saveSettings(context, loadSettings(context).copy(useCustomConfig = true))
    }

    fun resetToGeneratedConfig(context: Context): String {
        val settings = saveSettings(context, loadSettings(context).copy(useCustomConfig = false))
        ensureLayout(context)
        val generated = generateConfig(settings, rootDir(context))
        configFile(context).writeText(generated)
        return generated
    }

    fun sanitizeHost(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return "127.0.0.1"
        val valid = Regex("^[a-zA-Z0-9._-]+$").matches(trimmed)
        return if (valid) trimmed else "127.0.0.1"
    }

    /**
     * Generates a PCRE-free nginx.conf compatible with Linkora's Android ARM64
     * build (`--without-pcre --without-http_rewrite_module`) in single-process
     * foreground mode (`daemon off; master_process off;`).
     */
    fun generateConfig(settings: NginxSettings, root: File): String {
        val bodyTemp = File(root, "temp/body").absolutePath
        val proxyTemp = File(root, "temp/proxy").absolutePath
        val htmlRoot = File(root, "html").absolutePath
        val pidPath = File(root, "logs/nginx.pid").absolutePath
        val errorLog = File(root, "logs/error.log").absolutePath
        val accessLog = File(root, "logs/access.log").absolutePath
        val listenDirective = if (settings.lanAccess) {
            "${settings.listenPort}"
        } else {
            "127.0.0.1:${settings.listenPort}"
        }
        val locationBlock = when (settings.mode) {
            NginxMode.ReverseProxy -> """
        location / {
            proxy_pass http://${sanitizeHost(settings.upstreamHost)}:${settings.upstreamPort};
            proxy_http_version 1.1;
            proxy_set_header Host ${'$'}http_host;
            proxy_set_header X-Real-IP ${'$'}remote_addr;
            proxy_set_header X-Forwarded-For ${'$'}proxy_add_x_forwarded_for;
            proxy_set_header X-Forwarded-Proto ${'$'}scheme;
            proxy_set_header Connection "";
            proxy_connect_timeout 5s;
            proxy_read_timeout 60s;
        }"""

            NginxMode.StaticSite -> """
        location / {
            try_files ${'$'}uri ${'$'}uri/ =404;
        }"""
        }

        return """daemon off;
master_process off;
worker_processes 1;
pid $pidPath;
error_log $errorLog notice;

events {
    worker_connections 128;
}

http {
    default_type application/octet-stream;
    types {
        text/html                             html htm;
        text/css                              css;
        text/plain                            txt;
        application/javascript                js mjs;
        application/json                      json;
        image/png                             png;
        image/jpeg                            jpg jpeg;
        image/svg+xml                         svg;
        image/x-icon                          ico;
    }

    server_tokens off;
    sendfile on;
    keepalive_timeout 30;
    client_body_temp_path $bodyTemp;
    proxy_temp_path $proxyTemp;

    log_format linkora '${'$'}remote_addr "${'$'}request" ${'$'}status ${'$'}body_bytes_sent';
    access_log $accessLog linkora;

    server {
        listen $listenDirective;
        server_name localhost;
        root $htmlRoot;
        index index.html;

        location = /__linkora_nginx_health {
            default_type text/plain;
            add_header X-Linkora-Nginx "${NginxBinary.VERSION}" always;
            alias $htmlRoot/.linkora-health;
        }
$locationBlock
    }
}
"""
    }
}
