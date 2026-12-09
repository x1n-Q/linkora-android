package top.linkora.runtime.postgresql

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import top.linkora.module.contract.ILinkoraRuntime
import top.linkora.module.contract.LinkoraModuleWire
import top.linkora.module.contract.LinkoraPlatformContract
import java.util.concurrent.Executors

class PostgresqlRuntimeActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor { task ->
        Thread(task, "postgresql-ui-worker").apply { isDaemon = true }
    }

    @Volatile
    private var runtime: ILinkoraRuntime? = null
    private var bound = false
    private var showPassword = false
    private var lastCredentials: Map<String, String>? = null

    private lateinit var statusView: TextView
    private lateinit var credentialsView: TextView
    private lateinit var togglePasswordButton: Button
    private lateinit var copyUriButton: Button
    private lateinit var sqlInput: EditText
    private lateinit var sqlOutputView: TextView
    private lateinit var logView: TextView

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            runtime = service?.let { ILinkoraRuntime.Stub.asInterface(it) }
            refresh()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            runtime = null
            runOnUiThread { statusView.text = "Runtime disconnected" }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "PostgreSQL Runtime"
        setContentView(buildContent())
    }

    override fun onStart() {
        super.onStart()
        val intent = Intent(LinkoraPlatformContract.RUNTIME_DISCOVERY_ACTION).setPackage(packageName)
        bound = bindService(intent, connection, Context.BIND_AUTO_CREATE)
        if (!bound) statusView.text = "Could not connect to the PostgreSQL runtime service."
    }

    override fun onStop() {
        if (bound) unbindService(connection)
        bound = false
        runtime = null
        super.onStop()
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun buildContent(): android.view.View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(24))
        }

        root.addView(TextView(this).apply {
            text = "PostgreSQL ${BuildConfig.POSTGRESQL_VERSION}"
            textSize = 23f
            setTypeface(typeface, Typeface.BOLD)
        }, fullWidth())

        root.addView(TextView(this).apply {
            text = "Runs a local PostgreSQL server bound to 127.0.0.1 with SCRAM-SHA-256 authentication and app-private persistent storage."
            textSize = 14f
            setPadding(0, dp(8), 0, dp(14))
        }, fullWidth())

        statusView = TextView(this).apply {
            text = "Checking PostgreSQL runtime..."
            textSize = 15f
            typeface = Typeface.MONOSPACE
            setPadding(0, dp(4), 0, dp(12))
        }
        root.addView(statusView, fullWidth())

        root.addView(Button(this).apply {
            text = "Start PostgreSQL"
            setOnClickListener { runServerAction("start", "Starting PostgreSQL...") }
        }, fullWidth())

        root.addView(Button(this).apply {
            text = "Restart PostgreSQL"
            setOnClickListener { runServerAction("restart", "Restarting PostgreSQL...") }
        }, fullWidth())

        root.addView(Button(this).apply {
            text = "Stop PostgreSQL"
            setOnClickListener { runServerAction("stop", "Stopping PostgreSQL...") }
        }, fullWidth())

        root.addView(Button(this).apply {
            text = "Refresh status and logs"
            setOnClickListener { refresh() }
        }, fullWidth())

        root.addView(sectionHeading("Connection"), fullWidth())

        credentialsView = TextView(this).apply {
            text = "Start PostgreSQL to initialize local credentials."
            textSize = 13f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            setPadding(0, dp(4), 0, dp(8))
        }
        root.addView(credentialsView, fullWidth())

        val credActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        togglePasswordButton = Button(this).apply {
            text = "Show password"
            isEnabled = false
            setOnClickListener {
                showPassword = !showPassword
                renderCredentials()
            }
        }
        copyUriButton = Button(this).apply {
            text = "Copy URI"
            isEnabled = false
            setOnClickListener { copyConnectionUri() }
        }
        credActions.addView(togglePasswordButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        credActions.addView(copyUriButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(credActions, fullWidth())

        root.addView(sectionHeading("SQL Console"), fullWidth())

        sqlInput = EditText(this).apply {
            setText("SELECT version();")
            hint = "Enter SQL query"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            typeface = Typeface.MONOSPACE
            textSize = 13f
            minLines = 2
            gravity = Gravity.TOP or Gravity.START
        }
        root.addView(sqlInput, fullWidth())

        root.addView(Button(this).apply {
            text = "Run SQL"
            setOnClickListener { runSqlQuery() }
        }, fullWidth())

        sqlOutputView = TextView(this).apply {
            text = "No query executed yet."
            textSize = 13f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            setPadding(0, dp(6), 0, dp(12))
        }
        root.addView(sqlOutputView, fullWidth())

        root.addView(sectionHeading("Server Logs"), fullWidth())

        logView = TextView(this).apply {
            text = "No server logs yet."
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            setPadding(0, dp(4), 0, dp(12))
        }
        root.addView(logView, fullWidth())

        return ScrollView(this).apply {
            isFillViewport = true
            addView(root, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }

    private fun runServerAction(action: String, pendingMessage: String) {
        statusView.text = pendingMessage
        if (action == "start" || action == "restart") {
            val intent = Intent(this, PostgresqlRuntimeService::class.java)
                .setAction(PostgresqlRuntimeService.ACTION_START)
            startRuntimeService(intent)
        }
        worker.execute {
            val service = runtime
            if (service == null) {
                runOnUiThread { statusView.text = "PostgreSQL runtime service is not connected." }
                return@execute
            }
            val result = runCatching {
                LinkoraModuleWire.decode(
                    service.execute(LinkoraModuleWire.encode(mapOf("action" to action))),
                )
            }
            if (action == "stop") {
                runCatching {
                    stopService(Intent(this, PostgresqlRuntimeService::class.java))
                }
            }
            result.onFailure { error ->
                runOnUiThread {
                    statusView.text = error.message ?: "PostgreSQL $action failed."
                }
            }.onSuccess { response ->
                if (response["status"] == "error") {
                    runOnUiThread {
                        statusView.text = response["message"] ?: "PostgreSQL $action failed."
                    }
                }
            }
            refreshInternal()
        }
    }

    private fun runSqlQuery() {
        val query = sqlInput.text?.toString()?.trim().orEmpty()
        if (query.isBlank()) {
            sqlOutputView.text = "Enter a SQL query first."
            return
        }
        sqlOutputView.text = "Running query..."
        worker.execute {
            val service = runtime
            if (service == null) {
                runOnUiThread { sqlOutputView.text = "PostgreSQL runtime service is not connected." }
                return@execute
            }
            val result = runCatching {
                LinkoraModuleWire.decode(
                    service.execute(LinkoraModuleWire.encode(mapOf("action" to "sql", "query" to query))),
                )
            }
            runOnUiThread {
                result.onSuccess { response ->
                    val status = response["status"] ?: "error"
                    val output = response["output"]?.takeIf(String::isNotBlank)
                        ?: response["message"]?.takeIf(String::isNotBlank)
                        ?: "(no output)"
                    sqlOutputView.text = if (status == "ok") output else "Error: $output"
                }.onFailure { error ->
                    sqlOutputView.text = "Error: ${error.message ?: "SQL execution failed."}"
                }
            }
        }
    }

    private fun refresh() {
        worker.execute { refreshInternal() }
    }

    private fun refreshInternal() {
        val service = runtime ?: return
        val statusResult = runCatching { LinkoraModuleWire.decode(service.status("")) }
        val credsResult = runCatching {
            LinkoraModuleWire.decode(
                service.execute(LinkoraModuleWire.encode(mapOf("action" to "credentials"))),
            )
        }
        val logsResult = runCatching {
            LinkoraModuleWire.decode(
                service.execute(LinkoraModuleWire.encode(mapOf("action" to "logs"))),
            )
        }
        runOnUiThread {
            statusResult.onSuccess { state ->
                val status = state["status"] ?: "unknown"
                val host = state["host"] ?: "127.0.0.1"
                val port = state["port"] ?: "5432"
                val pid = state["pid"].orEmpty()
                statusView.text = buildString {
                    append("Status: ").append(status)
                    append("\nEndpoint: ").append(host).append(':').append(port)
                    if (pid.isNotBlank()) append(" (PID ").append(pid).append(')')
                }
            }.onFailure { error ->
                statusView.text = error.message ?: "Could not read PostgreSQL status."
            }

            val creds = credsResult.getOrNull()?.takeIf { it["status"] == "ok" }
            lastCredentials = creds
            renderCredentials()

            val logs = logsResult.getOrNull()?.get("output").orEmpty()
            logView.text = logs.ifBlank { "No server logs yet." }
        }
    }

    private fun renderCredentials() {
        val creds = lastCredentials
        if (creds == null) {
            credentialsView.text = "Start PostgreSQL to initialize local credentials."
            togglePasswordButton.isEnabled = false
            copyUriButton.isEnabled = false
            return
        }
        val host = creds["host"] ?: "127.0.0.1"
        val port = creds["port"] ?: "5432"
        val user = creds["username"] ?: "linkora"
        val database = creds["database"] ?: "postgres"
        val password = creds["password"].orEmpty()
        val displayedPassword = if (showPassword) password else "••••••••••••••••"
        credentialsView.text = "Host: $host\nPort: $port\nUser: $user\nDatabase: $database\nPassword: $displayedPassword"
        togglePasswordButton.isEnabled = true
        togglePasswordButton.text = if (showPassword) "Hide password" else "Show password"
        copyUriButton.isEnabled = true
    }

    private fun copyConnectionUri() {
        val creds = lastCredentials ?: return
        val host = creds["host"] ?: "127.0.0.1"
        val port = creds["port"] ?: "5432"
        val user = creds["username"] ?: "linkora"
        val database = creds["database"] ?: "postgres"
        val password = creds["password"].orEmpty()
        val uri = "postgresql://$user:$password@$host:$port/$database"
        val clipboard = getSystemService(ClipboardManager::class.java)
        clipboard.setPrimaryClip(ClipData.newPlainText("PostgreSQL URI", uri))
        Toast.makeText(this, "Connection URI copied", Toast.LENGTH_SHORT).show()
    }

    private fun startRuntimeService(intent: Intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
        else startService(intent)
    }

    private fun sectionHeading(label: String): TextView = TextView(this).apply {
        text = label
        textSize = 16f
        setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(16), 0, dp(4))
    }

    private fun fullWidth() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
    )

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
