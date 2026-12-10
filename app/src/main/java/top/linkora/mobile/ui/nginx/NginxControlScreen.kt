package top.linkora.mobile.ui.nginx

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.linkora.mobile.nginx.NginxBinary
import top.linkora.mobile.nginx.NginxControlUiState
import top.linkora.mobile.nginx.NginxMode
import top.linkora.mobile.nginx.NginxRuntimeState
import top.linkora.mobile.nginx.NginxSettings
import top.linkora.mobile.ui.theme.LinkoraTheme

@Composable
fun NginxControlScreen(
    runtimeState: NginxRuntimeState,
    controlState: NginxControlUiState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onStart: () -> Unit,
    onRestart: () -> Unit,
    onStop: () -> Unit,
    onUpdateSettings: (NginxSettings) -> Unit,
    onUpdateConfigDraft: (String) -> Unit,
    onTestConfig: () -> Unit,
    onSaveCustomConfig: () -> Unit,
    onResetDefaultConfig: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    var showEditor by rememberSaveable { mutableStateOf(false) }
    var listenPortDraft by rememberSaveable(controlState.settings.listenPort) {
        mutableStateOf(controlState.settings.listenPort.toString())
    }
    var upstreamPortDraft by rememberSaveable(controlState.settings.upstreamPort) {
        mutableStateOf(controlState.settings.upstreamPort.toString())
    }

    fun copyText(label: String, text: String) {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        clipboard?.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, "$label copied", Toast.LENGTH_SHORT).show()
    }

    val busy = runtimeState.isBusy || controlState.isBusy
    val running = runtimeState.isRunning

    Scaffold(
        containerColor = LinkoraTheme.colors.canvas,
        topBar = {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = LinkoraTheme.colors.surface,
                border = BorderStroke(1.dp, LinkoraTheme.colors.border),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .height(58.dp)
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                    Column(modifier = Modifier.weight(1f).padding(start = 4.dp)) {
                        Text(
                            text = "Nginx ${NginxBinary.VERSION}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = runtimeState.endpoint,
                            color = LinkoraTheme.colors.textSecondary,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                    IconButton(onClick = onRefresh, enabled = !busy) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh")
                    }
                }
            }
        },
    ) { scaffoldPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(scaffoldPadding)
                .windowInsetsPadding(WindowInsets.navigationBars),
        ) {
            if (busy) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = LinkoraTheme.colors.brand,
                    trackColor = LinkoraTheme.colors.actionSurface,
                )
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = LinkoraTheme.colors.surface,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, LinkoraTheme.colors.border),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                NginxMetricCell(
                                    label = "Status",
                                    value = if (running) "Running" else runtimeState.phase.name,
                                    valueColor = if (running) LinkoraTheme.colors.success else LinkoraTheme.colors.textSecondary,
                                    modifier = Modifier.weight(1f),
                                )
                                NginxMetricCell(
                                    label = "Mode",
                                    value = controlState.settings.mode.label,
                                    valueColor = LinkoraTheme.colors.textPrimary,
                                    modifier = Modifier.weight(1f),
                                )
                                NginxMetricCell(
                                    label = "Memory",
                                    value = runtimeState.memoryMb?.let { "$it MB" } ?: "--",
                                    valueColor = LinkoraTheme.colors.textPrimary,
                                    modifier = Modifier.weight(0.75f),
                                )
                            }
                            Text(
                                text = runtimeState.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = LinkoraTheme.colors.textSecondary,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (!running) {
                                    Button(
                                        onClick = onStart,
                                        enabled = !busy,
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                        shape = MaterialTheme.shapes.small,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = LinkoraTheme.colors.brandButton,
                                            contentColor = LinkoraTheme.colors.onBrandButton,
                                        ),
                                    ) {
                                        Text("Start Nginx", style = MaterialTheme.typography.labelLarge)
                                    }
                                } else {
                                    Button(
                                        onClick = onRestart,
                                        enabled = !busy,
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                        shape = MaterialTheme.shapes.small,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = LinkoraTheme.colors.brandButton,
                                            contentColor = LinkoraTheme.colors.onBrandButton,
                                        ),
                                    ) {
                                        Text("Restart", style = MaterialTheme.typography.labelLarge)
                                    }
                                    Button(
                                        onClick = onStop,
                                        enabled = !busy,
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                        shape = MaterialTheme.shapes.small,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = LinkoraTheme.colors.surface,
                                            contentColor = LinkoraTheme.colors.textPrimary,
                                        ),
                                        border = BorderStroke(1.dp, LinkoraTheme.colors.border),
                                    ) {
                                        Text("Stop", style = MaterialTheme.typography.labelLarge)
                                    }
                                }
                            }
                        }
                    }
                }

                controlState.error?.let { err ->
                    item {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            color = LinkoraTheme.colors.surface,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, LinkoraTheme.colors.brand),
                        ) {
                            Text(
                                text = err,
                                modifier = Modifier.padding(12.dp),
                                color = LinkoraTheme.colors.brand,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                    }
                }

                controlState.message?.let { msg ->
                    item {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            color = LinkoraTheme.colors.surface,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, LinkoraTheme.colors.border),
                        ) {
                            Text(
                                text = msg,
                                modifier = Modifier.padding(12.dp),
                                color = LinkoraTheme.colors.success,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }

                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = LinkoraTheme.colors.surface,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, LinkoraTheme.colors.border),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = "ROUTING MODE",
                                color = LinkoraTheme.colors.textSecondary,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.7.sp,
                            )
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                color = LinkoraTheme.colors.actionSurface,
                                shape = RoundedCornerShape(9.dp),
                                border = BorderStroke(1.dp, LinkoraTheme.colors.border),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(3.dp),
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    NginxMode.entries.forEach { mode ->
                                        val selected = controlState.settings.mode == mode
                                        Surface(
                                            modifier = Modifier
                                                .weight(1f)
                                                .heightIn(min = 42.dp)
                                                .clickable(enabled = !busy) {
                                                    onUpdateSettings(controlState.settings.copy(mode = mode))
                                                },
                                            color = if (selected) LinkoraTheme.colors.surface else Color.Transparent,
                                            shape = RoundedCornerShape(7.dp),
                                            border = if (selected) BorderStroke(1.dp, LinkoraTheme.colors.border) else null,
                                        ) {
                                            Text(
                                                text = mode.label,
                                                modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                                                textAlign = TextAlign.Center,
                                                color = if (selected) LinkoraTheme.colors.textPrimary else LinkoraTheme.colors.textSecondary,
                                                fontSize = 12.5.sp,
                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                                            )
                                        }
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedTextField(
                                    value = listenPortDraft,
                                    onValueChange = { listenPortDraft = it.filter(Char::isDigit).take(5) },
                                    modifier = Modifier.weight(1f),
                                    singleLine = true,
                                    label = { Text("Listen port") },
                                )
                                if (controlState.settings.mode == NginxMode.ReverseProxy) {
                                    OutlinedTextField(
                                        value = upstreamPortDraft,
                                        onValueChange = { upstreamPortDraft = it.filter(Char::isDigit).take(5) },
                                        modifier = Modifier.weight(1f),
                                        singleLine = true,
                                        label = { Text("Upstream port") },
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Allow LAN access", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        text = if (controlState.settings.lanAccess) "Listening on 0.0.0.0:${controlState.settings.listenPort}" else "Loopback 127.0.0.1 only",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = LinkoraTheme.colors.textSecondary,
                                    )
                                }
                                Switch(
                                    checked = controlState.settings.lanAccess,
                                    enabled = !busy,
                                    onCheckedChange = { lan ->
                                        onUpdateSettings(controlState.settings.copy(lanAccess = lan))
                                    },
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Button(
                                    onClick = {
                                        val lp = listenPortDraft.toIntOrNull() ?: controlState.settings.listenPort
                                        val up = upstreamPortDraft.toIntOrNull() ?: controlState.settings.upstreamPort
                                        onUpdateSettings(
                                            controlState.settings.copy(
                                                listenPort = lp,
                                                upstreamPort = up,
                                            ),
                                        )
                                    },
                                    enabled = !busy,
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                    shape = MaterialTheme.shapes.small,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = LinkoraTheme.colors.brandButton,
                                        contentColor = LinkoraTheme.colors.onBrandButton,
                                    ),
                                ) {
                                    Text("Apply", style = MaterialTheme.typography.labelLarge)
                                }
                                Button(
                                    onClick = onTestConfig,
                                    enabled = !busy,
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                    shape = MaterialTheme.shapes.small,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = LinkoraTheme.colors.surface,
                                        contentColor = LinkoraTheme.colors.textPrimary,
                                    ),
                                    border = BorderStroke(1.dp, LinkoraTheme.colors.border),
                                ) {
                                    Text("Test (nginx -t)", style = MaterialTheme.typography.labelLarge)
                                }
                            }
                        }
                    }
                }

                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = LinkoraTheme.colors.surface,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, LinkoraTheme.colors.border),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = if (controlState.settings.useCustomConfig) "nginx.conf (custom)" else "nginx.conf (generated)",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                )
                                TextButton(onClick = { showEditor = !showEditor }) {
                                    Text(if (showEditor) "Hide" else "Edit", color = LinkoraTheme.colors.brand)
                                }
                            }
                            if (showEditor) {
                                OutlinedTextField(
                                    value = controlState.configText,
                                    onValueChange = onUpdateConfigDraft,
                                    modifier = Modifier.fillMaxWidth(),
                                    minLines = 8,
                                    maxLines = 18,
                                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Button(
                                        onClick = onSaveCustomConfig,
                                        enabled = !busy,
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                        shape = MaterialTheme.shapes.small,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = LinkoraTheme.colors.brandButton,
                                            contentColor = LinkoraTheme.colors.onBrandButton,
                                        ),
                                    ) {
                                        Text("Validate & Save", style = MaterialTheme.typography.labelLarge)
                                    }
                                    Button(
                                        onClick = onResetDefaultConfig,
                                        enabled = !busy,
                                        modifier = Modifier.heightIn(min = 48.dp),
                                        shape = MaterialTheme.shapes.small,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = LinkoraTheme.colors.surface,
                                            contentColor = LinkoraTheme.colors.textPrimary,
                                        ),
                                        border = BorderStroke(1.dp, LinkoraTheme.colors.border),
                                    ) {
                                        Text("Reset", style = MaterialTheme.typography.labelLarge)
                                    }
                                }
                            }
                        }
                    }
                }

                item {
                    val logText = (controlState.logs.ifEmpty { runtimeState.logs }).joinToString("\n")
                        .ifBlank { "No Nginx log output yet." }
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = LinkoraTheme.colors.consoleBg,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, LinkoraTheme.colors.border),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "NGINX LOGS",
                                    color = LinkoraTheme.colors.consoleText.copy(alpha = 0.68f),
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace,
                                )
                                TextButton(onClick = { copyText("Nginx logs", logText) }) {
                                    Text("Copy", color = LinkoraTheme.colors.consoleText, fontSize = 11.5.sp)
                                }
                            }
                            Text(
                                text = logText,
                                color = LinkoraTheme.colors.consoleText,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.5.sp,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NginxMetricCell(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label.uppercase(),
            color = LinkoraTheme.colors.textSecondary,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.6.sp,
        )
        Text(
            text = value,
            color = valueColor,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
