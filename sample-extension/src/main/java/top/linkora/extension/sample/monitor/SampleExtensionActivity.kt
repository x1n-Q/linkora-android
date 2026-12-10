package top.linkora.extension.sample.monitor

import android.app.Activity
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.Log
import android.util.TypedValue
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import top.linkora.extension.sdk.LinkoraHostClient
import top.linkora.module.contract.ContractJson

/**
 * Sample community extension UI proving Linkora's capability-gated Host API (`ILinkoraHost`).
 *
 * On launch (and when tapping Refresh), it:
 * 1. Connects via [LinkoraHostClient] and calls `hello()`.
 * 2. Calls `runtimes.list` (requires `runtime.status`).
 * 3. Calls `runtime.stop` for `official.bun` (requires `runtime.control` — not granted by default)
 *    to verify least-privilege enforcement on ungranted capabilities.
 */
class SampleExtensionActivity : Activity() {

    private lateinit var summaryView: TextView
    private lateinit var listCardBody: TextView
    private lateinit var controlCardBody: TextView
    private lateinit var refreshButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val bgColor = if (dark) Color.parseColor("#0D1117") else Color.parseColor("#F5F7FA")
        val cardColor = if (dark) Color.parseColor("#161B22") else Color.parseColor("#FFFFFF")
        val borderColor = if (dark) Color.parseColor("#30363D") else Color.parseColor("#D0D7DE")
        val titleColor = if (dark) Color.parseColor("#F0F6FC") else Color.parseColor("#1F2328")
        val textColor = if (dark) Color.parseColor("#C9D1D9") else Color.parseColor("#24292F")
        val mutedColor = if (dark) Color.parseColor("#8B949E") else Color.parseColor("#57606A")
        val accentColor = if (dark) Color.parseColor("#2F81F7") else Color.parseColor("#0969DA")

        val density = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        fun cardDrawable(): GradientDrawable = GradientDrawable().apply {
            setColor(cardColor)
            cornerRadius = dp(12).toFloat()
            setStroke(dp(1), borderColor)
        }

        val root = ScrollView(this).apply {
            setBackgroundColor(bgColor)
            isFillViewport = true
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(42), dp(18), dp(28))
        }

        val title = TextView(this).apply {
            text = "Runtime Monitor"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            setTextColor(titleColor)
            typeface = Typeface.DEFAULT_BOLD
        }
        val subtitle = TextView(this).apply {
            text = "Community Extension (v3) · ILinkoraHost Capability Probe"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(mutedColor)
            setPadding(0, dp(4), 0, dp(14))
        }

        refreshButton = Button(this).apply {
            text = "Probe Host API"
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(accentColor)
                cornerRadius = dp(10).toFloat()
            }
            setOnClickListener { runHostProbe() }
        }

        fun makeCard(header: String): Pair<LinearLayout, TextView> {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = cardDrawable()
                setPadding(dp(14), dp(12), dp(14), dp(12))
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
                lp.topMargin = dp(12)
                layoutParams = lp
            }
            val head = TextView(this).apply {
                text = header
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(titleColor)
                typeface = Typeface.DEFAULT_BOLD
            }
            val body = TextView(this).apply {
                text = "Running probe..."
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(textColor)
                typeface = Typeface.MONOSPACE
                setPadding(0, dp(6), 0, 0)
            }
            card.addView(head)
            card.addView(body)
            return card to body
        }

        val (helloCard, helloBody) = makeCard("1. Host Handshake (ILinkoraHost.hello)")
        val (listCard, listBody) = makeCard("2. Read Status (runtimes.list · requires runtime.status)")
        val (ctrlCard, ctrlBody) = makeCard("3. Least-Privilege Check (runtime.stop · requires runtime.control)")

        summaryView = helloBody
        listCardBody = listBody
        controlCardBody = ctrlBody

        container.addView(title)
        container.addView(subtitle)
        container.addView(refreshButton)
        container.addView(helloCard)
        container.addView(listCard)
        container.addView(ctrlCard)
        root.addView(container)
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        runHostProbe()
    }

    private fun runHostProbe() {
        refreshButton.isEnabled = false
        summaryView.text = "Connecting to top.linkora.host.v2.BIND..."
        listCardBody.text = "Waiting..."
        controlCardBody.text = "Waiting..."

        Thread {
            val probeJson = linkedMapOf<String, Any?>()
            try {
                LinkoraHostClient(applicationContext).use { client ->
                    val hello = client.connect(5_000L)
                    probeJson["helloOk"] = hello.ok
                    probeJson["hostVersion"] = hello.hostVersion
                    probeJson["protocolVersion"] = hello.protocolVersion
                    probeJson["trustTier"] = hello.trustTier
                    probeJson["grantedCapabilities"] = hello.grantedCapabilities.sorted()

                    val listResp = client.call("runtimes.list")
                    probeJson["listOk"] = listResp["ok"]
                    probeJson["listError"] = listResp["error"]
                    probeJson["listCapability"] = listResp["capability"]
                    probeJson["listRuntimes"] = listResp["runtimes"]

                    val stopResp = client.call(
                        "runtime.stop",
                        mapOf("runtimeId" to "official.bun"),
                    )
                    probeJson["stopOk"] = stopResp["ok"]
                    probeJson["stopError"] = stopResp["error"]
                    probeJson["stopCapability"] = stopResp["capability"]

                    val helloText = buildString {
                        appendLine("ok: ${hello.ok}")
                        appendLine("hostVersion: ${hello.hostVersion} (v${hello.protocolVersion})")
                        appendLine("trustTier: ${hello.trustTier}")
                        append(
                            "granted: ${
                                if (hello.grantedCapabilities.isEmpty()) "(none)"
                                else hello.grantedCapabilities.sorted().joinToString(", ")
                            }",
                        )
                    }

                    val listText = if (listResp["ok"] == true) {
                        @Suppress("UNCHECKED_CAST")
                        val runtimes = (listResp["runtimes"] as? List<Map<String, Any?>>).orEmpty()
                        buildString {
                            appendLine("ALLOWED · ${runtimes.size} modular runtime(s)")
                            runtimes.forEach { rt ->
                                val id = rt["id"]
                                val name = rt["name"]
                                val ver = rt["version"]
                                val state = rt["state"]
                                val port = rt["port"]
                                val rssKb = (rt["rssKb"] as? Number)?.toLong()
                                val rssStr = rssKb?.let { "${it / 1024L} MB" } ?: "--"
                                appendLine("• $name $ver ($id)")
                                appendLine("  state=$state port=${port ?: "--"} ram=$rssStr")
                            }
                        }.trimEnd()
                    } else {
                        "DENIED (${listResp["error"]})\ncapability: ${listResp["capability"]}\n${listResp["message"]}"
                    }

                    val stopText = if (stopResp["ok"] == true) {
                        "ALLOWED (runtime.control was granted)"
                    } else {
                        "DENIED (${stopResp["error"]})\ncapability: ${stopResp["capability"]}\n${stopResp["message"]}"
                    }

                    Log.i(TAG, "LINKORA_EXT_PROBE: ${ContractJson.stringify(probeJson)}")
                    runOnUiThread {
                        summaryView.text = helloText
                        listCardBody.text = listText
                        controlCardBody.text = stopText
                        refreshButton.isEnabled = true
                    }
                }
            } catch (err: Exception) {
                probeJson["exception"] = err.message ?: err.javaClass.simpleName
                Log.e(TAG, "LINKORA_EXT_PROBE: ${ContractJson.stringify(probeJson)}", err)
                runOnUiThread {
                    summaryView.text = "ERROR: ${err.message}"
                    listCardBody.text = "Not executed"
                    controlCardBody.text = "Not executed"
                    refreshButton.isEnabled = true
                }
            }
        }.start()
    }

    companion object {
        private const val TAG = "SampleExtension"
    }
}
