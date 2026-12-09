package top.linkora.mobile.ui.database

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import top.linkora.mobile.ui.theme.LinkoraTheme
import top.linkora.mobile.valkey.ValkeyBinary
import top.linkora.mobile.valkey.ValkeyExplorerMode
import top.linkora.mobile.valkey.ValkeyExplorerState
import top.linkora.mobile.valkey.ValkeyKeyDetail
import top.linkora.mobile.valkey.ValkeyKeyEntry
import top.linkora.mobile.valkey.ValkeyRuntimeState

@Composable
fun ValkeyExplorerScreen(
    runtimeState: ValkeyRuntimeState,
    state: ValkeyExplorerState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onSetMode: (ValkeyExplorerMode) -> Unit,
    onInspectKey: (String) -> Unit,
    onClearSelection: () -> Unit,
    onSetKey: (key: String, value: String, ttlSeconds: Long?) -> Unit,
    onDeleteKey: (String) -> Unit,
    onUpdateCommand: (String) -> Unit,
    onRunCommand: (String?) -> Unit,
) {
    BackHandler {
        if (state.selectedKey != null) onClearSelection() else onBack()
    }
    val context = LocalContext.current
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var showAddForm by rememberSaveable { mutableStateOf(false) }
    var newKey by rememberSaveable { mutableStateOf("") }
    var newValue by rememberSaveable { mutableStateOf("") }
    var newTtl by rememberSaveable { mutableStateOf("") }

    fun copyText(label: String, text: String) {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        clipboard?.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, "$label copied", Toast.LENGTH_SHORT).show()
    }

    val filteredKeys = state.keys.filter {
        searchQuery.isBlank() || it.key.contains(searchQuery.trim(), ignoreCase = true)
    }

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
                    IconButton(onClick = { if (state.selectedKey != null) onClearSelection() else onBack() }) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                    Column(modifier = Modifier.weight(1f).padding(start = 4.dp)) {
                        Text(
                            text = "Valkey ${ValkeyBinary.VERSION}",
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
                    IconButton(onClick = onRefresh, enabled = !state.isLoading) {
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
            if (state.isLoading) {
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
                    ValkeyMetricsCard(runtimeState = runtimeState, state = state)
                }

                item {
                    ValkeyModeSwitch(
                        mode = state.mode,
                        onSelect = onSetMode,
                    )
                }

                state.error?.let { err ->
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
                            )
                        }
                    }
                }

                state.message?.let { msg ->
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

                if (state.mode == ValkeyExplorerMode.Keys) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                placeholder = { Text("Filter keys", fontSize = 13.sp) },
                            )
                            Button(
                                onClick = { showAddForm = !showAddForm },
                                modifier = Modifier.heightIn(min = 48.dp),
                                shape = MaterialTheme.shapes.small,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = LinkoraTheme.colors.brandButton,
                                    contentColor = LinkoraTheme.colors.onBrandButton,
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = null)
                                Text("Set", modifier = Modifier.padding(start = 4.dp), style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }

                    if (showAddForm) {
                        item {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                color = LinkoraTheme.colors.surface,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, LinkoraTheme.colors.border),
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text("Set string key", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    OutlinedTextField(
                                        value = newKey,
                                        onValueChange = { newKey = it },
                                        modifier = Modifier.fillMaxWidth(),
                                        singleLine = true,
                                        label = { Text("Key") },
                                    )
                                    OutlinedTextField(
                                        value = newValue,
                                        onValueChange = { newValue = it },
                                        modifier = Modifier.fillMaxWidth(),
                                        maxLines = 3,
                                        label = { Text("Value") },
                                    )
                                    OutlinedTextField(
                                        value = newTtl,
                                        onValueChange = { newTtl = it.filter(Char::isDigit) },
                                        modifier = Modifier.fillMaxWidth(),
                                        singleLine = true,
                                        label = { Text("TTL seconds (optional)") },
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Button(
                                            onClick = {
                                                val trimmedKey = newKey.trim()
                                                if (trimmedKey.isNotEmpty()) {
                                                    onSetKey(trimmedKey, newValue, newTtl.toLongOrNull())
                                                    newKey = ""
                                                    newValue = ""
                                                    newTtl = ""
                                                    showAddForm = false
                                                }
                                            },
                                            enabled = newKey.isNotBlank() && !state.isLoading,
                                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                            shape = MaterialTheme.shapes.small,
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = LinkoraTheme.colors.brandButton,
                                                contentColor = LinkoraTheme.colors.onBrandButton,
                                            ),
                                        ) {
                                            Text("Save key", style = MaterialTheme.typography.labelLarge)
                                        }
                                        TextButton(
                                            onClick = { showAddForm = false },
                                            modifier = Modifier.heightIn(min = 48.dp),
                                        ) {
                                            Text("Cancel", color = LinkoraTheme.colors.textSecondary)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    state.selectedKey?.let { detail ->
                        item {
                            ValkeyKeyDetailCard(
                                detail = detail,
                                isLoading = state.isLoading,
                                onCopy = { copyText("Value", detail.value) },
                                onDelete = { onDeleteKey(detail.key) },
                                onClose = onClearSelection,
                            )
                        }
                    }

                    if (filteredKeys.isEmpty()) {
                        item {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                color = LinkoraTheme.colors.surface,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, LinkoraTheme.colors.border),
                            ) {
                                Text(
                                    text = if (state.keys.isEmpty()) "No keys stored yet." else "No keys match \"$searchQuery\".",
                                    modifier = Modifier.padding(14.dp),
                                    color = LinkoraTheme.colors.textSecondary,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    } else {
                        items(filteredKeys, key = { it.key }) { entry ->
                            ValkeyKeyRow(
                                entry = entry,
                                selected = state.selectedKey?.key == entry.key,
                                onClick = { onInspectKey(entry.key) },
                            )
                        }
                    }
                } else {
                    item {
                        ValkeyCommandPanel(
                            commandInput = state.commandInput,
                            commandOutput = state.commandOutput,
                            lastElapsedMs = state.lastElapsedMs,
                            isLoading = state.isLoading,
                            onUpdateCommand = onUpdateCommand,
                            onRunCommand = onRunCommand,
                            onCopyOutput = { out -> copyText("Output", out) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ValkeyMetricsCard(
    runtimeState: ValkeyRuntimeState,
    state: ValkeyExplorerState,
) {
    val stats = state.stats
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = LinkoraTheme.colors.surface,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, LinkoraTheme.colors.border),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MetricCell(
                label = "Status",
                value = if (runtimeState.isRunning) "Running" else "Stopped",
                valueColor = if (runtimeState.isRunning) LinkoraTheme.colors.success else LinkoraTheme.colors.textSecondary,
                modifier = Modifier.weight(1f),
            )
            MetricCell(
                label = "Keys",
                value = stats?.keyCount?.toString() ?: state.keys.size.toString(),
                valueColor = LinkoraTheme.colors.textPrimary,
                modifier = Modifier.weight(1f),
            )
            MetricCell(
                label = "Memory",
                value = stats?.usedMemoryHuman ?: "${runtimeState.memoryMb} MB",
                valueColor = LinkoraTheme.colors.textPrimary,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun MetricCell(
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

@Composable
private fun ValkeyModeSwitch(
    mode: ValkeyExplorerMode,
    onSelect: (ValkeyExplorerMode) -> Unit,
) {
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
            listOf(
                ValkeyExplorerMode.Keys to "Keys",
                ValkeyExplorerMode.Command to "Command",
            ).forEach { (item, label) ->
                val selected = mode == item
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 42.dp)
                        .clickable { onSelect(item) },
                    color = if (selected) LinkoraTheme.colors.surface else Color.Transparent,
                    shape = RoundedCornerShape(7.dp),
                    border = if (selected) BorderStroke(1.dp, LinkoraTheme.colors.border) else null,
                ) {
                    Text(
                        text = label,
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
}

@Composable
private fun ValkeyKeyRow(
    entry: ValkeyKeyEntry,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val ttlLabel = when {
        entry.ttlSeconds < 0L -> "No TTL"
        else -> "${entry.ttlSeconds}s"
    }
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        color = LinkoraTheme.colors.surface,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) LinkoraTheme.colors.brand else LinkoraTheme.colors.border,
        ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = entry.key,
                modifier = Modifier.weight(1f).padding(end = 8.dp),
                color = LinkoraTheme.colors.textPrimary,
                fontFamily = FontFamily.Monospace,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${entry.type.uppercase()} · $ttlLabel",
                color = LinkoraTheme.colors.textSecondary,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
            )
        }
    }
}

@Composable
private fun ValkeyKeyDetailCard(
    detail: ValkeyKeyDetail,
    isLoading: Boolean,
    onCopy: () -> Unit,
    onDelete: () -> Unit,
    onClose: () -> Unit,
) {
    val ttlLabel = if (detail.ttlSeconds < 0L) "Persistent" else "Expires in ${detail.ttlSeconds}s"
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = LinkoraTheme.colors.surface,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, LinkoraTheme.colors.brand),
    ) {
        Column(
            modifier = Modifier.padding(13.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = detail.key,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.5.sp,
                        color = LinkoraTheme.colors.textPrimary,
                    )
                    Text(
                        text = "${detail.type.uppercase()} · $ttlLabel",
                        style = MaterialTheme.typography.labelSmall,
                        color = LinkoraTheme.colors.textSecondary,
                    )
                }
                TextButton(onClick = onClose) {
                    Text("Close", color = LinkoraTheme.colors.textSecondary)
                }
            }
            HorizontalDivider(color = LinkoraTheme.colors.border)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = LinkoraTheme.colors.consoleBg,
                shape = RoundedCornerShape(8.dp),
            ) {
                Text(
                    text = detail.value.ifEmpty { "(empty)" },
                    modifier = Modifier.padding(10.dp),
                    color = LinkoraTheme.colors.consoleText,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onCopy,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    shape = MaterialTheme.shapes.small,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = LinkoraTheme.colors.surface,
                        contentColor = LinkoraTheme.colors.textPrimary,
                    ),
                    border = BorderStroke(1.dp, LinkoraTheme.colors.border),
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null)
                    Text("Copy", modifier = Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelLarge)
                }
                Button(
                    onClick = onDelete,
                    enabled = !isLoading,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    shape = MaterialTheme.shapes.small,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = LinkoraTheme.colors.brandButton,
                        contentColor = LinkoraTheme.colors.onBrandButton,
                    ),
                ) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = null)
                    Text("Delete", modifier = Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
private fun ValkeyCommandPanel(
    commandInput: String,
    commandOutput: String?,
    lastElapsedMs: Long?,
    isLoading: Boolean,
    onUpdateCommand: (String) -> Unit,
    onRunCommand: (String?) -> Unit,
    onCopyOutput: (String) -> Unit,
) {
    val presets = listOf("PING", "DBSIZE", "INFO memory", "SET hello world", "GET hello")
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            presets.forEach { preset ->
                Surface(
                    modifier = Modifier.clickable(enabled = !isLoading) { onRunCommand(preset) },
                    color = LinkoraTheme.colors.surface,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, LinkoraTheme.colors.border),
                ) {
                    Text(
                        text = preset,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.5.sp,
                        color = LinkoraTheme.colors.textPrimary,
                    )
                }
            }
        }

        OutlinedTextField(
            value = commandInput,
            onValueChange = onUpdateCommand,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Valkey command") },
            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
        )

        Button(
            onClick = { onRunCommand(null) },
            enabled = commandInput.isNotBlank() && !isLoading,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            shape = MaterialTheme.shapes.small,
            colors = ButtonDefaults.buttonColors(
                containerColor = LinkoraTheme.colors.brandButton,
                contentColor = LinkoraTheme.colors.onBrandButton,
            ),
        ) {
            Text("Run command", style = MaterialTheme.typography.labelLarge)
        }

        if (commandOutput != null) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = LinkoraTheme.colors.consoleBg,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, LinkoraTheme.colors.border),
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = lastElapsedMs?.let { "OUTPUT · ${it} ms" } ?: "OUTPUT",
                            color = LinkoraTheme.colors.consoleText.copy(alpha = 0.68f),
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                        )
                        TextButton(onClick = { onCopyOutput(commandOutput) }) {
                            Text("Copy", color = LinkoraTheme.colors.consoleText, fontSize = 11.5.sp)
                        }
                    }
                    Text(
                        text = commandOutput,
                        color = LinkoraTheme.colors.consoleText,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                    )
                }
            }
        }
    }
}
