package top.linkora.runtime.postgresql

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsetsController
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
    private var busy = false
    private var serverRunning = false
    private var showPassword = false
    private var lastCredentials: Map<String, String>? = null
    private var lastLogText = ""
    private var darkMode = false
    private var themePref = THEME_SYSTEM
    private lateinit var palette: RuntimePalette

    private lateinit var statusBadgeView: TextView
    private lateinit var themeButton: TextView
    private lateinit var endpointView: TextView
    private lateinit var messageView: TextView
    private lateinit var startButton: Button
    private lateinit var restartButton: Button
    private lateinit var stopButton: Button
    private lateinit var refreshButton: Button
    private lateinit var credentialsView: TextView
    private lateinit var togglePasswordButton: Button
    private lateinit var copyUriButton: Button
    private lateinit var sqlInput: EditText
    private lateinit var runSqlButton: Button
    private lateinit var sqlOutputView: TextView
    private lateinit var logScrollView: ScrollView
    private lateinit var logView: TextView

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            runtime = service?.let { ILinkoraRuntime.Stub.asInterface(it) }
            refresh()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            runtime = null
            runOnUiThread {
                serverRunning = false
                setBadge("Disconnected", STATE_MUTED)
                messageView.text = "Service disconnected."
                updateControlStates()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        themePref = readThemePreference()
        darkMode = resolveDarkMode(themePref)
        palette = if (darkMode) DARK_PALETTE else LIGHT_PALETTE
        title = "PostgreSQL"
        setContentView(buildContent())
        configureSystemBars()
    }

    override fun onStart() {
        super.onStart()
        val intent = Intent(LinkoraPlatformContract.RUNTIME_DISCOVERY_ACTION).setPackage(packageName)
        bound = bindService(intent, connection, Context.BIND_AUTO_CREATE)
        if (!bound) {
            setBadge("Failed", STATE_ERROR)
            messageView.text = "Service unavailable."
            updateControlStates()
        }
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

    private fun readThemePreference(): String =
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_THEME, THEME_SYSTEM) ?: THEME_SYSTEM

    private fun cycleThemePreference() {
        val next = when (themePref) {
            THEME_SYSTEM -> THEME_DARK
            THEME_DARK -> THEME_LIGHT
            else -> THEME_SYSTEM
        }
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_THEME, next)
            .apply()
        recreate()
    }

    private fun resolveDarkMode(pref: String): Boolean = when (pref) {
        THEME_DARK -> true
        THEME_LIGHT -> false
        else -> (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
    }

    private fun themeButtonLabel(): String = when (themePref) {
        THEME_DARK -> "Dark"
        THEME_LIGHT -> "Light"
        else -> "Auto"
    }

    private fun configureSystemBars() {
        window.statusBarColor = palette.surface
        window.navigationBarColor = palette.canvas
        window.decorView.setBackgroundColor(palette.canvas)
        val decor = window.decorView
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            decor.post {
                runCatching {
                    val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                        WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                    window.insetsController?.setSystemBarsAppearance(
                        if (darkMode) 0 else mask,
                        mask,
                    )
                }
            }
        } else {
            @Suppress("DEPRECATION")
            decor.systemUiVisibility = if (darkMode) {
                0
            } else {
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            }
        }
    }

    private fun buildContent(): View {
        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.canvas)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(palette.surface)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val titleBlock = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleBlock.addView(TextView(this).apply {
            text = "PostgreSQL"
            textSize = 19f
            setTextColor(palette.textPrimary)
            setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
        })
        titleBlock.addView(TextView(this).apply {
            text = "v${BuildConfig.POSTGRESQL_VERSION} · Loopback SQL"
            textSize = 12f
            setTextColor(palette.textSecondary)
            typeface = Typeface.MONOSPACE
            setPadding(0, dp(2), 0, 0)
        })
        header.addView(titleBlock, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        themeButton = TextView(this).apply {
            text = themeButtonLabel()
            contentDescription = "Theme: ${themeButtonLabel()}. Tap to switch."
            textSize = 11.5f
            setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
            setTextColor(palette.textSecondary)
            gravity = Gravity.CENTER
            minHeight = dp(36)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = roundedDrawable(palette.actionSurface, palette.border, dp(8))
            setOnClickListener { cycleThemePreference() }
        }
        header.addView(themeButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { rightMargin = dp(8) })

        statusBadgeView = TextView(this).apply {
            text = "Stopped"
            textSize = 11.5f
            setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
            setPadding(dp(11), dp(6), dp(11), dp(6))
        }
        setBadge("Stopped", STATE_MUTED)
        header.addView(statusBadgeView)
        shell.addView(header, fullWidth())
        shell.addView(dividerView())

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(24))
        }

        // Server Lifecycle Card
        body.addView(sectionLabel("SERVER"))
        val serverCard = cardContainer()
        endpointView = TextView(this).apply {
            text = "127.0.0.1:5432"
            textSize = 15.5f
            typeface = Typeface.MONOSPACE
            setTextColor(palette.textPrimary)
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
        }
        serverCard.addView(endpointView, fullWidth())
        messageView = TextView(this).apply {
            text = "SCRAM-SHA-256 · Loopback only"
            textSize = 12.5f
            setTextColor(palette.textSecondary)
            setPadding(0, dp(4), 0, dp(12))
        }
        serverCard.addView(messageView, fullWidth())

        val primaryRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        startButton = styledButton("Start server", primary = true) {
            runServerAction("start", "Starting...")
        }
        restartButton = styledButton("Restart", primary = false) {
            runServerAction("restart", "Restarting...")
        }
        primaryRow.addView(startButton, weighted(1f, rightMargin = dp(8)))
        primaryRow.addView(restartButton, weighted(1f))
        serverCard.addView(primaryRow, fullWidth(bottomMargin = dp(8)))

        val secondaryRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        stopButton = styledButton("Stop server", primary = false, danger = true) {
            runServerAction("stop", "Stopping...")
        }
        refreshButton = styledButton("Refresh", primary = false) { refresh() }
        secondaryRow.addView(stopButton, weighted(1f, rightMargin = dp(8)))
        secondaryRow.addView(refreshButton, weighted(1f))
        serverCard.addView(secondaryRow, fullWidth())
        body.addView(serverCard, fullWidth(bottomMargin = dp(16)))

        // Connection Credentials Card
        body.addView(sectionLabel("CONNECTION"))
        val connCard = cardContainer()
        credentialsView = TextView(this).apply {
            text = "Start server to initialize credentials."
            textSize = 12.5f
            typeface = Typeface.MONOSPACE
            setTextColor(palette.textPrimary)
            setTextIsSelectable(true)
            setPadding(0, 0, 0, dp(10))
        }
        connCard.addView(credentialsView, fullWidth())
        val credRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        togglePasswordButton = styledButton("Show password", primary = false) {
            showPassword = !showPassword
            renderCredentials()
        }
        copyUriButton = styledButton("Copy URI", primary = false) { copyConnectionUri() }
        credRow.addView(togglePasswordButton, weighted(1f, rightMargin = dp(8)))
        credRow.addView(copyUriButton, weighted(1f))
        connCard.addView(credRow, fullWidth())
        body.addView(connCard, fullWidth(bottomMargin = dp(16)))

        // SQL Console Card
        body.addView(sectionHeaderWithAction("SQL CONSOLE", "Copy result") {
            copyText("SQL result", sqlOutputView.text?.toString().orEmpty())
        })
        val sqlCard = cardContainer()
        val presetRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        presetRow.addView(chipButton("Version") {
            sqlInput.setText("SELECT version();")
            if (serverRunning && !busy) runSqlQuery()
        }, weighted(1f, rightMargin = dp(6)))
        presetRow.addView(chipButton("Tables") {
            sqlInput.setText(
                "SELECT table_schema || '.' || table_name FROM information_schema.tables " +
                    "WHERE table_schema NOT IN ('pg_catalog', 'information_schema') ORDER BY 1;",
            )
            if (serverRunning && !busy) runSqlQuery()
        }, weighted(1f, rightMargin = dp(6)))
        presetRow.addView(chipButton("Databases") {
            sqlInput.setText("SELECT datname FROM pg_database WHERE NOT datistemplate ORDER BY 1;")
            if (serverRunning && !busy) runSqlQuery()
        }, weighted(1f))
        sqlCard.addView(presetRow, fullWidth(bottomMargin = dp(10)))

        sqlInput = EditText(this).apply {
            setText("SELECT version();")
            hint = "SQL query"
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            typeface = Typeface.MONOSPACE
            textSize = 13f
            setTextColor(palette.textPrimary)
            setHintTextColor(palette.textSecondary)
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = roundedDrawable(palette.actionSurface, palette.border, dp(8))
        }
        sqlCard.addView(sqlInput, fullWidth(bottomMargin = dp(10)))

        runSqlButton = styledButton("Run SQL", primary = true) { runSqlQuery() }
        sqlCard.addView(runSqlButton, fullWidth(bottomMargin = dp(10)))

        sqlOutputView = terminalView("No query run yet.")
        sqlCard.addView(sqlOutputView, fullWidth())
        body.addView(sqlCard, fullWidth(bottomMargin = dp(16)))

        // Server Logs Card
        body.addView(sectionHeaderWithAction("SERVER LOGS", "Copy") {
            copyText("PostgreSQL logs", lastLogText)
        })
        val logsCard = cardContainer()
        logView = TextView(this).apply {
            text = "No logs yet."
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(palette.consoleText)
            setTextIsSelectable(true)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            minLines = 6
        }
        logScrollView = ScrollView(this).apply {
            background = roundedDrawable(palette.consoleBg, palette.border, dp(8))
            isNestedScrollingEnabled = true
            addView(logView, fullWidth())
        }
        logsCard.addView(logScrollView, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(200),
        ))
        body.addView(logsCard, fullWidth())

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(body, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        shell.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        updateControlStates()
        return shell
    }

    private fun copyText(label: String, content: String) {
        if (content.isBlank() || content == "No logs yet." || content == "No query run yet.") {
            Toast.makeText(this, "Nothing to copy", Toast.LENGTH_SHORT).show()
            return
        }
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText(label, content))
        Toast.makeText(this, "$label copied", Toast.LENGTH_SHORT).show()
    }

    private fun runServerAction(action: String, pendingMessage: String) {
        if (busy) return
        busy = true
        setBadge(if (action == "stop") "Stopping" else "Starting", STATE_ACCENT)
        messageView.text = pendingMessage
        updateControlStates()

        if (action == "start" || action == "restart") {
            startRuntimeService(
                Intent(this, PostgresqlRuntimeService::class.java)
                    .setAction(PostgresqlRuntimeService.ACTION_START),
            )
        }
        worker.execute {
            val service = runtime
            if (service == null) {
                runOnUiThread {
                    busy = false
                    setBadge("Disconnected", STATE_ERROR)
                    messageView.text = "Service not connected."
                    updateControlStates()
                }
                return@execute
            }
            var actionError: String? = null
            runCatching {
                LinkoraModuleWire.decode(
                    service.execute(LinkoraModuleWire.encode(mapOf("action" to action))),
                )
            }.onFailure { error ->
                actionError = error.message ?: "PostgreSQL $action failed."
            }.onSuccess { response ->
                if (response["status"] == "error") {
                    actionError = response["message"] ?: "PostgreSQL $action failed."
                }
            }
            if (action == "stop") {
                runCatching { stopService(Intent(this, PostgresqlRuntimeService::class.java)) }
            }
            refreshInternal(overrideMessage = actionError)
        }
    }

    private fun runSqlQuery() {
        if (busy) return
        val query = sqlInput.text?.toString()?.trim().orEmpty()
        if (query.isBlank()) {
            sqlOutputView.text = "Enter a SQL query."
            return
        }
        busy = true
        sqlOutputView.text = "Running..."
        updateControlStates()
        worker.execute {
            val service = runtime
            if (service == null) {
                runOnUiThread {
                    busy = false
                    sqlOutputView.text = "Service not connected."
                    updateControlStates()
                }
                return@execute
            }
            val startedAt = System.currentTimeMillis()
            val result = runCatching {
                LinkoraModuleWire.decode(
                    service.execute(LinkoraModuleWire.encode(mapOf("action" to "sql", "query" to query))),
                )
            }
            val elapsedMs = System.currentTimeMillis() - startedAt
            runOnUiThread {
                busy = false
                result.onSuccess { response ->
                    val status = response["status"] ?: "error"
                    val output = response["output"]?.takeIf(String::isNotBlank)
                        ?: response["message"]?.takeIf(String::isNotBlank)
                        ?: "(no rows)"
                    sqlOutputView.text = if (status == "ok") {
                        "$output\n-- ${elapsedMs} ms"
                    } else {
                        "Error (${elapsedMs} ms): $output"
                    }
                }.onFailure { error ->
                    sqlOutputView.text = "Error: ${error.message ?: "SQL execution failed."}"
                }
                updateControlStates()
            }
        }
    }

    private fun refresh() {
        worker.execute { refreshInternal(overrideMessage = null) }
    }

    private fun refreshInternal(overrideMessage: String?) {
        val service = runtime ?: run {
            runOnUiThread {
                busy = false
                updateControlStates()
            }
            return
        }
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
            busy = false
            statusResult.onSuccess { state ->
                val status = state["status"] ?: "stopped"
                val host = state["host"] ?: "127.0.0.1"
                val port = state["port"] ?: "5432"
                val pid = state["pid"].orEmpty()
                serverRunning = status == "running"
                endpointView.text = if (serverRunning && pid.isNotBlank()) {
                    "$host:$port · PID $pid"
                } else {
                    "$host:$port"
                }
                if (serverRunning) {
                    setBadge("Running", STATE_RUNNING)
                    messageView.text = overrideMessage ?: "Accepting SCRAM-SHA-256 connections."
                } else {
                    val errorMsg = overrideMessage ?: state["message"]?.takeIf(String::isNotBlank)
                    setBadge(if (errorMsg != null) "Failed" else "Stopped", if (errorMsg != null) STATE_ERROR else STATE_MUTED)
                    messageView.text = errorMsg ?: "SCRAM-SHA-256 · Loopback only"
                }
            }.onFailure { error ->
                serverRunning = false
                setBadge("Failed", STATE_ERROR)
                messageView.text = overrideMessage ?: error.message ?: "Status check failed."
            }

            credsResult.onSuccess { creds ->
                if (creds["status"] == "ok") {
                    lastCredentials = creds
                    renderCredentials()
                }
            }

            val nextLog = logsResult.getOrNull()?.get("output").orEmpty().ifBlank { "No logs yet." }
            if (nextLog != lastLogText) {
                val savedY = logScrollView.scrollY
                lastLogText = nextLog
                logView.text = nextLog
                logScrollView.post { logScrollView.scrollTo(0, savedY) }
            }
            updateControlStates()
        }
    }

    private fun renderCredentials() {
        val creds = lastCredentials
        if (creds == null) {
            credentialsView.text = "Start server to initialize credentials."
            togglePasswordButton.text = "Show password"
            return
        }
        val host = creds["host"] ?: "127.0.0.1"
        val port = creds["port"] ?: "5432"
        val user = creds["user"] ?: "linkora"
        val database = creds["database"] ?: "postgres"
        val password = creds["password"].orEmpty()
        val maskedPassword = if (showPassword || password.isBlank()) password else "•".repeat(16)
        credentialsView.text = buildString {
            appendLine("Host:     $host")
            appendLine("Port:     $port")
            appendLine("User:     $user")
            appendLine("Database: $database")
            append("Password: $maskedPassword")
        }
        togglePasswordButton.text = if (showPassword) "Hide password" else "Show password"
    }

    private fun copyConnectionUri() {
        val uri = lastCredentials?.get("uri").orEmpty()
        if (uri.isBlank()) {
            Toast.makeText(this, "Start server first", Toast.LENGTH_SHORT).show()
            return
        }
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("PostgreSQL URI", uri))
        Toast.makeText(this, "Connection URI copied", Toast.LENGTH_SHORT).show()
    }

    private fun updateControlStates() {
        val connected = runtime != null
        val idle = connected && !busy
        startButton.isEnabled = idle && !serverRunning
        restartButton.isEnabled = idle && serverRunning
        stopButton.isEnabled = idle && serverRunning
        refreshButton.isEnabled = idle
        runSqlButton.isEnabled = idle && serverRunning
        togglePasswordButton.isEnabled = lastCredentials != null
        copyUriButton.isEnabled = lastCredentials != null
        listOf(
            startButton, restartButton, stopButton, refreshButton,
            runSqlButton, togglePasswordButton, copyUriButton,
        ).forEach { it.alpha = if (it.isEnabled) 1f else 0.45f }
    }

    private fun setBadge(label: String, state: Int) {
        statusBadgeView.text = label
        val (bg, border, fg) = when (state) {
            STATE_RUNNING -> Triple(palette.successSoft, palette.successBorder, palette.success)
            STATE_ERROR -> Triple(palette.dangerSoft, palette.dangerBorder, palette.danger)
            STATE_ACCENT -> Triple(palette.brandSoft, palette.brandBorder, palette.brand)
            else -> Triple(palette.actionSurface, palette.border, palette.textSecondary)
        }
        statusBadgeView.setTextColor(fg)
        statusBadgeView.background = roundedDrawable(bg, border, dp(999))
    }

    private fun startRuntimeService(intent: Intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
        else startService(intent)
    }

    private fun sectionLabel(label: String): TextView = TextView(this).apply {
        text = label
        textSize = 11f
        letterSpacing = 0.08f
        setTextColor(palette.textSecondary)
        setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
        setPadding(dp(2), 0, 0, dp(6))
    }

    private fun sectionHeaderWithAction(label: String, actionLabel: String, onAction: () -> Unit): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), 0, dp(2), dp(6))
            addView(TextView(this@PostgresqlRuntimeActivity).apply {
                text = label
                textSize = 11f
                letterSpacing = 0.08f
                setTextColor(palette.textSecondary)
                setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(TextView(this@PostgresqlRuntimeActivity).apply {
                text = actionLabel
                textSize = 12f
                setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                setTextColor(palette.brand)
                setPadding(dp(10), dp(6), dp(10), dp(6))
                minHeight = dp(36)
                gravity = Gravity.CENTER
                setOnClickListener { onAction() }
            })
        }

    private fun cardContainer(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = roundedDrawable(palette.surface, palette.border, dp(12))
        setPadding(dp(16), dp(14), dp(16), dp(14))
    }

    private fun terminalView(initialText: String): TextView = TextView(this).apply {
        text = initialText
        textSize = 12f
        typeface = Typeface.MONOSPACE
        setTextColor(palette.consoleText)
        setTextIsSelectable(true)
        background = roundedDrawable(palette.consoleBg, palette.border, dp(8))
        setPadding(dp(12), dp(10), dp(12), dp(10))
        minLines = 3
    }

    private fun styledButton(
        label: String,
        primary: Boolean,
        danger: Boolean = false,
        onClick: () -> Unit,
    ): Button = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 13.5f
        setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
        stateListAnimator = null
        minHeight = dp(48)
        minimumHeight = dp(48)
        setPadding(dp(12), dp(10), dp(12), dp(10))
        when {
            primary -> {
                setTextColor(palette.onBrandButton)
                background = roundedDrawable(palette.brandButton, palette.brandButton, dp(10))
            }
            danger -> {
                setTextColor(palette.danger)
                background = roundedDrawable(palette.dangerSoft, palette.dangerBorder, dp(10))
            }
            else -> {
                setTextColor(palette.textPrimary)
                background = roundedDrawable(palette.actionSurface, palette.border, dp(10))
            }
        }
        setOnClickListener { onClick() }
    }

    private fun chipButton(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 12f
        setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
        setTextColor(palette.textPrimary)
        background = roundedDrawable(palette.actionSurface, palette.border, dp(8))
        stateListAnimator = null
        minHeight = dp(42)
        minimumHeight = dp(42)
        setPadding(dp(8), dp(6), dp(8), dp(6))
        setOnClickListener { onClick() }
    }

    private fun dividerView(): View = View(this).apply {
        setBackgroundColor(palette.border)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
    }

    private fun roundedDrawable(fill: Int, stroke: Int, radiusPx: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = radiusPx.toFloat()
            setStroke(dp(1), stroke)
        }

    private fun fullWidth(bottomMargin: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            this.bottomMargin = bottomMargin
        }

    private fun weighted(weight: Float, rightMargin: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight).apply {
            this.rightMargin = rightMargin
        }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private data class RuntimePalette(
        val canvas: Int,
        val surface: Int,
        val actionSurface: Int,
        val textPrimary: Int,
        val textSecondary: Int,
        val border: Int,
        val brand: Int,
        val brandButton: Int,
        val onBrandButton: Int,
        val brandSoft: Int,
        val brandBorder: Int,
        val success: Int,
        val successSoft: Int,
        val successBorder: Int,
        val danger: Int,
        val dangerSoft: Int,
        val dangerBorder: Int,
        val consoleBg: Int,
        val consoleText: Int,
    )

    companion object {
        private const val PREFS_NAME = "linkora_postgresql_ui"
        private const val KEY_THEME = "theme_mode"
        private const val THEME_SYSTEM = "system"
        private const val THEME_LIGHT = "light"
        private const val THEME_DARK = "dark"
        private const val STATE_MUTED = 0
        private const val STATE_RUNNING = 1
        private const val STATE_ERROR = 2
        private const val STATE_ACCENT = 3

        private val LIGHT_PALETTE = RuntimePalette(
            canvas = Color.parseColor("#F7F8F6"),
            surface = Color.parseColor("#FFFFFF"),
            actionSurface = Color.parseColor("#F0F2EF"),
            textPrimary = Color.parseColor("#202421"),
            textSecondary = Color.parseColor("#5F6860"),
            border = Color.parseColor("#D8DDD8"),
            brand = Color.parseColor("#813C42"),
            brandButton = Color.parseColor("#813C42"),
            onBrandButton = Color.parseColor("#F7F8F6"),
            brandSoft = Color.parseColor("#F5E9EA"),
            brandBorder = Color.parseColor("#DFC0C1"),
            success = Color.parseColor("#267553"),
            successSoft = Color.parseColor("#EBF5F0"),
            successBorder = Color.parseColor("#B8DFCD"),
            danger = Color.parseColor("#A23F3B"),
            dangerSoft = Color.parseColor("#FAECEA"),
            dangerBorder = Color.parseColor("#DDB6B2"),
            consoleBg = Color.parseColor("#20231F"),
            consoleText = Color.parseColor("#E9E8E1"),
        )

        private val DARK_PALETTE = RuntimePalette(
            canvas = Color.parseColor("#171916"),
            surface = Color.parseColor("#1D201C"),
            actionSurface = Color.parseColor("#292C26"),
            textPrimary = Color.parseColor("#F0EFE9"),
            textSecondary = Color.parseColor("#A6A99F"),
            border = Color.parseColor("#383C34"),
            brand = Color.parseColor("#C96F79"),
            brandButton = Color.parseColor("#9E4751"),
            onBrandButton = Color.parseColor("#F8F6EF"),
            brandSoft = Color.parseColor("#362426"),
            brandBorder = Color.parseColor("#673E43"),
            success = Color.parseColor("#7AD1A6"),
            successSoft = Color.parseColor("#1E3328"),
            successBorder = Color.parseColor("#335945"),
            danger = Color.parseColor("#E88B84"),
            dangerSoft = Color.parseColor("#382321"),
            dangerBorder = Color.parseColor("#69403C"),
            consoleBg = Color.parseColor("#10120F"),
            consoleText = Color.parseColor("#E5E5DD"),
        )
    }
}
