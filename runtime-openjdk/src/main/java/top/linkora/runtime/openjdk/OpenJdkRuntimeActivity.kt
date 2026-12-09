package top.linkora.runtime.openjdk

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
import android.os.Handler
import android.os.IBinder
import android.os.Looper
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
import java.util.Locale
import java.util.concurrent.Executors

class OpenJdkRuntimeActivity : Activity() {
    private data class StoredJar(val id: String, val name: String, val sizeBytes: Long)

    private val worker = Executors.newSingleThreadExecutor { task ->
        Thread(task, "openjdk-ui-worker").apply { isDaemon = true }
    }
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var runtime: ILinkoraRuntime? = null
    private var bound = false
    private var processRunning = false
    private var hasStoredJar = false
    private var storedJars: List<StoredJar> = emptyList()
    private var lastJarsSignature = ""
    private var lastRunStartedAtMs: Long? = null
    private var lastRunDurationMs: Long? = null
    private var argsExpanded = false
    private var lastLogText = ""
    private var darkMode = false
    private var themePref = THEME_SYSTEM
    private lateinit var palette: RuntimePalette

    private lateinit var statusBadgeView: TextView
    private lateinit var themeButton: TextView
    private lateinit var jarSummaryView: TextView
    private lateinit var messageView: TextView
    private lateinit var argsToggleView: TextView
    private lateinit var argsInputView: EditText
    private lateinit var recentHeaderView: TextView
    private lateinit var recentCardView: LinearLayout
    private lateinit var chooseJarButton: Button
    private lateinit var runLastButton: Button
    private lateinit var stopButton: Button
    private lateinit var refreshButton: Button
    private lateinit var logScrollView: ScrollView
    private lateinit var logView: TextView
    private lateinit var copyLogButton: TextView

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            runtime = service?.let { ILinkoraRuntime.Stub.asInterface(it) }
            refresh()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            runtime = null
            runOnUiThread {
                processRunning = false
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
        title = "OpenJDK"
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
        mainHandler.removeCallbacksAndMessages(null)
        if (bound) unbindService(connection)
        bound = false
        runtime = null
        super.onStop()
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }

    @Deprecated("Use the document picker provided by Android")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != PICK_JAR_REQUEST || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        runCatching {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        lastRunStartedAtMs = System.currentTimeMillis()
        lastRunDurationMs = null
        val intent = Intent(this, OpenJdkRuntimeService::class.java)
            .setAction(OpenJdkRuntimeService.ACTION_RUN_JAR)
            .setData(uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startRuntimeService(intent)
        setBadge("Starting", STATE_ACCENT)
        messageView.text = "Starting JAR..."
        scheduleAutoRefresh()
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
            text = "OpenJDK"
            textSize = 19f
            setTextColor(palette.textPrimary)
            setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
        })
        titleBlock.addView(TextView(this).apply {
            text = "v${BuildConfig.OPENJDK_VERSION} · Java 17"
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
            text = "Ready"
            textSize = 11.5f
            setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
            setPadding(dp(11), dp(6), dp(11), dp(6))
        }
        setBadge("Ready", STATE_MUTED)
        header.addView(statusBadgeView)
        shell.addView(header, fullWidth())
        shell.addView(dividerView())

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(24))
        }

        body.addView(sectionLabel("RUNTIME"))
        val controlCard = cardContainer()
        jarSummaryView = TextView(this).apply {
            text = "No JAR selected"
            textSize = 15.5f
            typeface = Typeface.MONOSPACE
            setTextColor(palette.textPrimary)
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            maxLines = 2
        }
        controlCard.addView(jarSummaryView, fullWidth())
        messageView = TextView(this).apply {
            text = "512 MiB heap · Only run trusted JARs"
            textSize = 12.5f
            setTextColor(palette.textSecondary)
            setPadding(0, dp(4), 0, dp(14))
        }
        controlCard.addView(messageView, fullWidth())

        chooseJarButton = styledButton("Choose JAR (.jar)", primary = true) {
            startActivityForResult(
                Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .setType("*/*")
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION),
                PICK_JAR_REQUEST,
            )
        }
        controlCard.addView(chooseJarButton, fullWidth())

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        runLastButton = styledButton("Run last", primary = false) {
            val firstId = storedJars.firstOrNull()?.id
            val rawArgs = collectArguments()
            if (firstId != null && rawArgs.isNotEmpty()) {
                runStoredJar(firstId, storedJars.first().name)
            } else {
                lastRunStartedAtMs = System.currentTimeMillis()
                lastRunDurationMs = null
                startRuntimeService(
                    Intent(this@OpenJdkRuntimeActivity, OpenJdkRuntimeService::class.java)
                        .setAction(OpenJdkRuntimeService.ACTION_RUN_STORED_JAR),
                )
                setBadge("Starting", STATE_ACCENT)
                messageView.text = "Starting last JAR..."
                scheduleAutoRefresh()
            }
        }
        stopButton = styledButton("Stop", primary = false, danger = true) {
            lastRunStartedAtMs = null
            startRuntimeService(
                Intent(this@OpenJdkRuntimeActivity, OpenJdkRuntimeService::class.java)
                    .setAction(OpenJdkRuntimeService.ACTION_STOP),
            )
            setBadge("Stopping", STATE_ACCENT)
            messageView.text = "Stopping..."
            scheduleAutoRefresh()
        }
        refreshButton = styledButton("Refresh", primary = false) { refresh() }
        row.addView(runLastButton, rowButtonParams(0, dp(4)))
        row.addView(stopButton, rowButtonParams(dp(4), dp(4)))
        row.addView(refreshButton, rowButtonParams(dp(4), 0))
        controlCard.addView(row, fullWidth(topMargin = dp(8)))

        // Collapsed-by-default CLI arguments editor
        argsToggleView = TextView(this).apply {
            text = "Arguments (optional) ▸"
            textSize = 12f
            setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
            setTextColor(palette.textSecondary)
            setPadding(dp(2), dp(12), dp(2), dp(4))
            setOnClickListener {
                argsExpanded = !argsExpanded
                argsToggleView.text = if (argsExpanded) "Arguments (optional) ▾" else "Arguments (optional) ▸"
                argsInputView.visibility = if (argsExpanded) View.VISIBLE else View.GONE
            }
        }
        controlCard.addView(argsToggleView, fullWidth())
        argsInputView = EditText(this).apply {
            hint = "One argument per line (passed on Run)"
            textSize = 12.5f
            typeface = Typeface.MONOSPACE
            setTextColor(palette.textPrimary)
            setHintTextColor(palette.textSecondary)
            background = roundedDrawable(palette.actionSurface, palette.border, dp(8))
            setPadding(dp(10), dp(10), dp(10), dp(10))
            minLines = 2
            maxLines = 4
            gravity = Gravity.TOP or Gravity.START
            visibility = View.GONE
        }
        controlCard.addView(argsInputView, fullWidth(topMargin = dp(4)))
        body.addView(controlCard, fullWidth(bottomMargin = dp(16)))

        recentHeaderView = sectionLabel("RECENT JARS").apply { visibility = View.GONE }
        body.addView(recentHeaderView, fullWidth())
        recentCardView = cardContainer().apply { visibility = View.GONE }
        body.addView(recentCardView, fullWidth(bottomMargin = dp(16)))

        val logHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), 0, dp(2), dp(6))
        }
        logHeader.addView(TextView(this).apply {
            text = "OUTPUT"
            textSize = 11f
            letterSpacing = 0.08f
            setTextColor(palette.textSecondary)
            setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        copyLogButton = TextView(this).apply {
            text = "Copy"
            contentDescription = "Copy output"
            textSize = 12f
            setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
            setTextColor(palette.brand)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            minHeight = dp(36)
            gravity = Gravity.CENTER
            setOnClickListener { copyOutput() }
        }
        logHeader.addView(copyLogButton)
        body.addView(logHeader, fullWidth())

        val logCard = cardContainer()
        logView = TextView(this).apply {
            text = "No output yet."
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(palette.consoleText)
            setTextIsSelectable(true)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            minLines = 10
        }
        logScrollView = ScrollView(this).apply {
            background = roundedDrawable(palette.consoleBg, palette.border, dp(10))
            isNestedScrollingEnabled = true
            addView(logView, fullWidth())
        }
        logCard.addView(logScrollView, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(320),
        ))
        body.addView(logCard, fullWidth())

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(body, fullWidth())
        }
        shell.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        updateControlStates()
        return shell
    }

    private fun collectArguments(): String = argsInputView.text?.toString().orEmpty()
        .lines()
        .map(String::trim)
        .filter(String::isNotEmpty)
        .joinToString("\n")

    private fun runStoredJar(jarId: String, label: String) {
        val service = runtime ?: return
        val args = collectArguments()
        lastRunStartedAtMs = System.currentTimeMillis()
        lastRunDurationMs = null
        setBadge("Starting", STATE_ACCENT)
        jarSummaryView.text = label
        messageView.text = "Starting $label..."
        worker.execute {
            runCatching {
                service.execute(
                    LinkoraModuleWire.encode(
                        buildMap {
                            put("action", "run")
                            put("jarId", jarId)
                            if (args.isNotEmpty()) put("arguments", args)
                        },
                    ),
                )
            }
            runOnUiThread { scheduleAutoRefresh() }
        }
    }

    private fun parseStoredJars(raw: String): List<StoredJar> = raw
        .lines()
        .mapNotNull { line ->
            val parts = line.split('\t')
            if (parts.size < 2 || parts[0].isBlank()) return@mapNotNull null
            StoredJar(
                id = parts[0],
                name = parts[1].ifBlank { "${parts[0]}.jar" },
                sizeBytes = parts.getOrNull(2)?.toLongOrNull() ?: 0L,
            )
        }

    private fun renderRecentJars(jars: List<StoredJar>) {
        val sig = jars.joinToString("|") { "${it.id}:${it.name}:${it.sizeBytes}" } + "|$processRunning"
        if (sig == lastJarsSignature) return
        lastJarsSignature = sig
        recentCardView.removeAllViews()
        if (jars.isEmpty()) {
            recentHeaderView.visibility = View.GONE
            recentCardView.visibility = View.GONE
            return
        }
        recentHeaderView.visibility = View.VISIBLE
        recentCardView.visibility = View.VISIBLE
        jars.take(5).forEachIndexed { index, item ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, if (index == 0) 0 else dp(8), 0, if (index == jars.take(5).lastIndex) 0 else dp(8))
            }
            val meta = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            meta.addView(TextView(this).apply {
                text = item.name
                textSize = 13.5f
                typeface = Typeface.MONOSPACE
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(palette.textPrimary)
                maxLines = 1
            })
            meta.addView(TextView(this).apply {
                text = formatBytes(item.sizeBytes)
                textSize = 11.5f
                setTextColor(palette.textSecondary)
            })
            row.addView(meta, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val runBtn = TextView(this).apply {
                text = "Run"
                textSize = 12f
                setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
                setTextColor(palette.brand)
                gravity = Gravity.CENTER
                minHeight = dp(38)
                setPadding(dp(14), dp(8), dp(14), dp(8))
                background = roundedDrawable(palette.brandSoft, palette.brandBorder, dp(8))
                isEnabled = !processRunning
                alpha = if (processRunning) 0.45f else 1f
                setOnClickListener { runStoredJar(item.id, item.name) }
            }
            row.addView(runBtn)
            recentCardView.addView(row, fullWidth())
            if (index < jars.take(5).lastIndex) {
                recentCardView.addView(dividerView())
            }
        }
    }

    private fun formatBytes(bytes: Long): String = when {
        bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MiB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> String.format(Locale.US, "%.1f KiB", bytes / 1024.0)
        else -> "$bytes B"
    }

    private fun formatElapsed(ms: Long?): String = when {
        ms == null || ms < 0L -> ""
        ms < 1000L -> " · ${ms}ms"
        else -> String.format(Locale.US, " · %.1fs", ms / 1000.0)
    }

    private fun copyOutput() {
        val text = lastLogText.ifBlank { logView.text?.toString().orEmpty() }
        if (text.isBlank() || text == "No output yet.") {
            Toast.makeText(this, "No output to copy", Toast.LENGTH_SHORT).show()
            return
        }
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("OpenJDK output", text))
        Toast.makeText(this, "Output copied", Toast.LENGTH_SHORT).show()
    }

    private fun scheduleAutoRefresh() {
        mainHandler.removeCallbacksAndMessages(null)
        mainHandler.postDelayed({ if (bound) refresh() }, 800L)
        mainHandler.postDelayed({ if (bound) refresh() }, 2_000L)
    }

    private fun refresh() {
        worker.execute {
            val service = runtime ?: return@execute
            val statusResult = runCatching { LinkoraModuleWire.decode(service.status("")) }
            val logsResult = runCatching {
                LinkoraModuleWire.decode(service.execute(LinkoraModuleWire.encode(mapOf("action" to "logs"))))
            }
            val listResult = runCatching {
                LinkoraModuleWire.decode(service.execute(LinkoraModuleWire.encode(mapOf("action" to "list"))))
            }
            runOnUiThread {
                statusResult.onSuccess { state ->
                    val status = state["status"].orEmpty().lowercase()
                    val jarName = state["jarName"]?.takeIf(String::isNotBlank)
                    val exitCode = state["exitCode"].orEmpty()
                    val msg = state["message"]?.takeIf(String::isNotBlank)
                    storedJars = parseStoredJars(listResult.getOrNull()?.get("jars").orEmpty())
                    hasStoredJar = jarName != null || storedJars.isNotEmpty()
                    processRunning = status == "running" || status == "starting"
                    if (!processRunning && lastRunStartedAtMs != null) {
                        lastRunDurationMs = (System.currentTimeMillis() - lastRunStartedAtMs!!).coerceAtLeast(0L)
                        lastRunStartedAtMs = null
                    }
                    val elapsedSuffix = formatElapsed(lastRunDurationMs)
                    jarSummaryView.text = jarName ?: storedJars.firstOrNull()?.name ?: if (hasStoredJar) "Stored JAR" else "No JAR selected"
                    when {
                        status == "running" -> {
                            setBadge("Running", STATE_RUNNING)
                            messageView.text = "Running on Java ${BuildConfig.OPENJDK_VERSION}"
                            scheduleAutoRefresh()
                        }
                        status == "starting" -> {
                            setBadge("Starting", STATE_ACCENT)
                            messageView.text = "Starting Java ${BuildConfig.OPENJDK_VERSION}..."
                            scheduleAutoRefresh()
                        }
                        msg != null || status == "error" || status == "failed" -> {
                            setBadge("Failed", STATE_ERROR)
                            messageView.text = msg ?: "Execution failed."
                        }
                        exitCode == "0" -> {
                            setBadge("Completed", STATE_RUNNING)
                            messageView.text = "Exit code 0$elapsedSuffix"
                        }
                        exitCode.isNotBlank() -> {
                            setBadge("Failed", STATE_ERROR)
                            messageView.text = "Exit code $exitCode$elapsedSuffix"
                        }
                        hasStoredJar -> {
                            setBadge("Ready", STATE_MUTED)
                            messageView.text = "512 MiB heap · Only run trusted JARs"
                        }
                        else -> {
                            setBadge("Stopped", STATE_MUTED)
                            messageView.text = "512 MiB heap · Only run trusted JARs"
                        }
                    }
                    renderRecentJars(storedJars)
                }.onFailure { error ->
                    processRunning = false
                    setBadge("Failed", STATE_ERROR)
                    messageView.text = error.message ?: "Status check failed."
                }
                val nextLog = logsResult.getOrNull()?.get("output").orEmpty().ifBlank { "No output yet." }
                if (nextLog != lastLogText) {
                    val savedY = logScrollView.scrollY
                    lastLogText = nextLog
                    logView.text = nextLog
                    logScrollView.post { logScrollView.scrollTo(0, savedY) }
                }
                updateControlStates()
            }
        }
    }

    private fun updateControlStates() {
        val connected = runtime != null
        chooseJarButton.isEnabled = connected
        chooseJarButton.alpha = if (connected) 1f else 0.45f
        runLastButton.isEnabled = connected && hasStoredJar && !processRunning
        runLastButton.alpha = if (runLastButton.isEnabled) 1f else 0.45f
        stopButton.isEnabled = connected && processRunning
        stopButton.alpha = if (stopButton.isEnabled) 1f else 0.45f
        refreshButton.isEnabled = connected
        refreshButton.alpha = if (connected) 1f else 0.45f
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

    private fun cardContainer(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = roundedDrawable(palette.surface, palette.border, dp(12))
        setPadding(dp(16), dp(14), dp(16), dp(14))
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
        setPadding(dp(14), dp(10), dp(14), dp(10))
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

    private fun rowButtonParams(left: Int, right: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            leftMargin = left
            rightMargin = right
        }

    private fun dividerView(): View = View(this).apply {
        setBackgroundColor(palette.border)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
    }

    private fun fullWidth(topMargin: Int = 0, bottomMargin: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            this.topMargin = topMargin
            this.bottomMargin = bottomMargin
        }

    private fun roundedDrawable(fill: Int, stroke: Int, radiusPx: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = radiusPx.toFloat()
            setStroke(dp(1), stroke)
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
        private const val PICK_JAR_REQUEST = 4109
        private const val PREFS_NAME = "linkora_openjdk_ui"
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
