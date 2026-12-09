package top.linkora.mobile.ui.database

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.linkora.mobile.database.DatabaseExplorerMode
import top.linkora.mobile.database.DatabaseExplorerState
import top.linkora.mobile.database.DatabaseQueryResult
import top.linkora.mobile.database.DatabaseTable
import top.linkora.mobile.ui.theme.LinkoraTheme

@Composable
fun DatabaseExplorerScreen(
    state: DatabaseExplorerState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onSetMode: (DatabaseExplorerMode) -> Unit,
    onShowTables: () -> Unit,
    onSelectTable: (String) -> Unit,
    onUpdateQuery: (String) -> Unit,
    onRunQuery: () -> Unit,
    onChooseSqlImport: () -> Unit = {},
    onConfirmSqlImport: () -> Unit = {},
    onDismissSqlImport: () -> Unit = {},
) {
    BackHandler(onBack = onBack)
    var tableSearch by rememberSaveable { mutableStateOf("") }

    state.pendingImport?.let { pending ->
        AlertDialog(
            onDismissRequest = onDismissSqlImport,
            containerColor = LinkoraTheme.colors.surface,
            title = { Text("Import SQL into MariaDB?") },
            text = {
                Text(
                    "Additive import of ${pending.fileName} into MariaDB (existing tables are not dropped).",
                )
            },
            confirmButton = {
                TextButton(onClick = onConfirmSqlImport) {
                    Text("Import", color = LinkoraTheme.colors.brand, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissSqlImport) {
                    Text("Cancel", color = LinkoraTheme.colors.textPrimary)
                }
            },
        )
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
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                    Text(
                        text = "MariaDB",
                        modifier = Modifier.padding(start = 6.dp).weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    IconButton(onClick = onChooseSqlImport, enabled = !state.isLoading) {
                        Icon(Icons.Rounded.UploadFile, contentDescription = "Import SQL", modifier = Modifier.size(20.dp))
                    }
                    IconButton(onClick = onRefresh, enabled = !state.isLoading) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", modifier = Modifier.size(20.dp))
                    }
                }
            }
        },
    ) { scaffoldPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(scaffoldPadding)
                .windowInsetsPadding(WindowInsets.navigationBars),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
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
                            DatabaseExplorerMode.Tables to "Tables",
                            DatabaseExplorerMode.Sql to "SQL",
                        ).forEach { (mode, label) ->
                            val selected = state.mode == mode
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { onSetMode(mode) },
                                color = if (selected) LinkoraTheme.colors.surface else Color.Transparent,
                                shape = RoundedCornerShape(7.dp),
                                border = if (selected) BorderStroke(1.dp, LinkoraTheme.colors.border) else null,
                            ) {
                                Text(
                                    text = label,
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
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

            if (state.isLoading) {
                item {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = LinkoraTheme.colors.brand,
                        trackColor = LinkoraTheme.colors.border,
                    )
                }
            }

            state.error?.let { error ->
                item { ExplorerNotice(error, error = true) }
            }
            state.message?.let { message ->
                item { ExplorerNotice(message, error = false) }
            }

            when (state.mode) {
                DatabaseExplorerMode.Tables -> {
                    if (state.selectedTable == null) {
                        val filteredTables = if (tableSearch.isBlank()) {
                            state.tables
                        } else {
                            state.tables.filter { it.name.contains(tableSearch.trim(), ignoreCase = true) }
                        }
                        item {
                            val subtitle = if (tableSearch.isBlank()) {
                                "Tables (${state.tables.size})"
                            } else {
                                "Tables (${filteredTables.size}/${state.tables.size})"
                            }
                            Text(subtitle, style = MaterialTheme.typography.titleLarge)
                        }
                        if (state.tables.isNotEmpty()) {
                            item {
                                OutlinedTextField(
                                    value = tableSearch,
                                    onValueChange = { tableSearch = it },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true,
                                    placeholder = { Text("Search tables") },
                                )
                            }
                        }
                        if (!state.isLoading && filteredTables.isEmpty()) {
                            item {
                                if (tableSearch.isNotBlank() && state.tables.isNotEmpty()) {
                                    ExplorerNotice("No tables match \"${tableSearch.trim()}\".", error = false)
                                } else {
                                    EmptyDatabase()
                                }
                            }
                        }
                        items(filteredTables, key = DatabaseTable::name) { table ->
                            TableRow(table = table, onClick = { onSelectTable(table.name) })
                        }
                    } else {
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = state.selectedTable,
                                        style = MaterialTheme.typography.titleLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "Read-only preview",
                                        color = LinkoraTheme.colors.textSecondary,
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                                ExplorerButton("All tables", onShowTables, primary = false)
                            }
                        }
                        state.result?.let { result ->
                            item { ResultGrid(result) }
                        }
                    }
                }

                DatabaseExplorerMode.Sql -> {
                    item {
                        Text("Read-only SQL", style = MaterialTheme.typography.titleLarge)
                        Text(
                            text = "SELECT, SHOW, DESCRIBE, DESC, and EXPLAIN are supported.",
                            modifier = Modifier.padding(top = 3.dp),
                            color = LinkoraTheme.colors.textSecondary,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    item {
                        OutlinedTextField(
                            value = state.query,
                            onValueChange = onUpdateQuery,
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("SQL query") },
                            minLines = 5,
                            maxLines = 12,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                fontFamily = FontFamily.Monospace,
                            ),
                            enabled = !state.isLoading,
                        )
                    }
                    item {
                        ExplorerButton(
                            label = "Run query",
                            onClick = onRunQuery,
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !state.isLoading,
                        )
                    }
                    state.result?.let { result ->
                        item { ResultGrid(result) }
                    }
                }
            }
        }
    }
}

@Composable
private fun TableRow(table: DatabaseTable, onClick: () -> Unit) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        color = LinkoraTheme.colors.surface,
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(1.dp, LinkoraTheme.colors.border),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 15.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = table.name,
                modifier = Modifier.weight(1f),
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = table.estimatedRows?.let { "~$it rows" } ?: "Open",
                color = LinkoraTheme.colors.textSecondary,
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

@Composable
private fun ResultGrid(result: DatabaseQueryResult) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = LinkoraTheme.colors.surface,
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(1.dp, LinkoraTheme.colors.border),
    ) {
        if (result.columns.isEmpty()) {
            Text("The query returned no columns.", modifier = Modifier.padding(16.dp))
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
            ) {
                ResultRow(values = result.columns, header = true)
                result.rows.forEach { row ->
                    HorizontalDivider(color = LinkoraTheme.colors.border)
                    ResultRow(values = row, header = false)
                }
                if (result.rows.isEmpty()) {
                    HorizontalDivider(color = LinkoraTheme.colors.border)
                    Text(
                        text = "No rows",
                        modifier = Modifier.padding(14.dp),
                        color = LinkoraTheme.colors.textSecondary,
                    )
                }
            }
        }
    }
}

@Composable
private fun ResultRow(values: List<String>, header: Boolean) {
    Row {
        values.forEach { value ->
            Text(
                text = value,
                modifier = Modifier
                    .width(148.dp)
                    .padding(horizontal = 10.dp, vertical = 11.dp),
                color = if (header) LinkoraTheme.colors.brand else LinkoraTheme.colors.textPrimary,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                fontWeight = if (header) FontWeight.Bold else FontWeight.Normal,
                maxLines = if (header) 2 else 4,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun EmptyDatabase() {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = LinkoraTheme.colors.surface,
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(1.dp, LinkoraTheme.colors.border),
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Text("No tables yet", style = MaterialTheme.typography.titleMedium)
            Text(
                text = "Start your project once so it can create its database tables, then refresh.",
                modifier = Modifier.padding(top = 5.dp),
                color = LinkoraTheme.colors.textSecondary,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun ExplorerNotice(text: String, error: Boolean) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = if (error) LinkoraTheme.colors.brand.copy(alpha = 0.07f) else LinkoraTheme.colors.surface,
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(1.dp, if (error) LinkoraTheme.colors.brand else LinkoraTheme.colors.border),
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(12.dp),
            color = if (error) LinkoraTheme.colors.brand else LinkoraTheme.colors.textSecondary,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun ExplorerButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = true,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 48.dp),
        shape = MaterialTheme.shapes.small,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (primary) LinkoraTheme.colors.brandButton else LinkoraTheme.colors.surface,
            contentColor = if (primary) LinkoraTheme.colors.onBrandButton else LinkoraTheme.colors.textPrimary,
            disabledContainerColor = LinkoraTheme.colors.disabledSurface,
            disabledContentColor = LinkoraTheme.colors.disabledText,
        ),
        border = if (primary) null else BorderStroke(1.dp, LinkoraTheme.colors.border),
        contentPadding = PaddingValues(horizontal = 13.dp, vertical = 8.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
}
