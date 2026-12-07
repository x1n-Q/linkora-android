package top.linkora.runtime.openjdk

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import top.linkora.module.contract.ILinkoraRuntime
import top.linkora.module.contract.LinkoraModuleWire

class OpenJdkRuntimeActivity : Activity() {
    private var runtime: ILinkoraRuntime? = null
    private var bound = false
    private lateinit var statusView: TextView
    private lateinit var logView: TextView

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            runtime = service?.let { ILinkoraRuntime.Stub.asInterface(it) }
            refresh()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            runtime = null
            statusView.text = "Runtime disconnected"
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "OpenJDK Runtime"
        setContentView(buildContent())
    }

    override fun onStart() {
        super.onStart()
        val intent = Intent("top.linkora.runtime.v2.BIND").setPackage(packageName)
        bound = bindService(intent, connection, Context.BIND_AUTO_CREATE)
        if (!bound) statusView.text = "Could not connect to the runtime service."
    }

    override fun onStop() {
        if (bound) unbindService(connection)
        bound = false
        runtime = null
        super.onStop()
    }

    @Deprecated("Use the document picker provided by Android")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != PICK_JAR_REQUEST || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        runCatching {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val intent = Intent(this, OpenJdkRuntimeService::class.java)
            .setAction(OpenJdkRuntimeService.ACTION_RUN_JAR)
            .setData(uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startRuntimeService(intent)
        statusView.text = "Importing JAR and starting Java 17..."
    }

    private fun buildContent(): android.view.View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(16))
        }
        root.addView(TextView(this).apply {
            text = "OpenJDK ${BuildConfig.OPENJDK_VERSION}"
            textSize = 23f
            setTypeface(typeface, Typeface.BOLD)
        }, fullWidth())
        root.addView(TextView(this).apply {
            text = "JAR code runs with this runtime app's UID and permissions, including its network access. Only run code you trust; this is not an additional sandbox. Java heap is limited to 512 MiB and imported JAR storage to 512 MiB."
            textSize = 14f
            setPadding(0, dp(8), 0, dp(18))
        }, fullWidth())
        root.addView(Button(this).apply {
            text = "Choose JAR"
            setOnClickListener {
                startActivityForResult(
                    Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .setType("application/java-archive")
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION),
                    PICK_JAR_REQUEST,
                )
            }
        }, fullWidth())
        root.addView(Button(this).apply {
            text = "Run last JAR"
            setOnClickListener {
                startRuntimeService(Intent(this@OpenJdkRuntimeActivity, OpenJdkRuntimeService::class.java)
                    .setAction(OpenJdkRuntimeService.ACTION_RUN_STORED_JAR))
                statusView.text = "Starting the last imported JAR..."
            }
        }, fullWidth())
        root.addView(Button(this).apply {
            text = "Stop Java process"
            setOnClickListener {
                startRuntimeService(Intent(this@OpenJdkRuntimeActivity, OpenJdkRuntimeService::class.java)
                    .setAction(OpenJdkRuntimeService.ACTION_STOP))
                statusView.text = "Stopping Java process..."
            }
        }, fullWidth())
        root.addView(Button(this).apply {
            text = "Refresh status and logs"
            setOnClickListener { refresh() }
        }, fullWidth())
        statusView = TextView(this).apply {
            text = "Checking runtime..."
            textSize = 16f
            setPadding(0, dp(12), 0, dp(12))
        }
        root.addView(statusView, fullWidth())
        logView = TextView(this).apply {
            textSize = 13f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
        }
        val scroll = ScrollView(this).apply {
            addView(logView, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return root
    }

    private fun refresh() {
        val service = runtime ?: return
        runCatching {
            val state = LinkoraModuleWire.decode(service.status(""))
            statusView.text = buildString {
                append(state["status"] ?: "unknown")
                state["jarName"]?.takeIf(String::isNotBlank)?.let { append(" | ").append(it) }
                state["message"]?.takeIf(String::isNotBlank)?.let { append("\n").append(it) }
            }
            val logs = LinkoraModuleWire.decode(service.execute(LinkoraModuleWire.encode(mapOf("action" to "logs"))))
            logView.text = logs["output"].orEmpty().ifBlank { "No process output yet." }
        }.onFailure {
            statusView.text = it.message ?: "Could not read runtime status."
        }
    }

    private fun startRuntimeService(intent: Intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
        else startService(intent)
    }

    private fun fullWidth() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
    )

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val PICK_JAR_REQUEST = 4107
    }
}
