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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.linkora.mobile.runtime.RuntimePackInspection
import top.linkora.mobile.runtime.RuntimePackState
import top.linkora.mobile.sqlite.SqliteBackupEntry
import top.linkora.mobile.sqlite.SqliteDatabaseEntry
import top.linkora.mobile.sqlite.SqliteExplorerState
import top.linkora.mobile.sqlite.SqliteExplorerTab
import top.linkora.mobile.sqlite.SqliteTableInfo
import top.linkora.mobile.ui.theme.LinkoraTheme

@Composable
fun SqliteExplorerScreen(
    state: SqliteExplorerState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onOpenRuntimeManager: () -> Unit,
    onSelectDatabase: (String) -> Unit,
    onUpdateNewDatabaseName: (String) -> Unit,
    onCreateDatabase: () -> Unit,
    onSetTab: (SqliteExplorerTab) -> Unit,
    onShowAllTables: () -> Unit,
    onSelectTable: (String) -> Unit,
    onUpdateQuery: (String) -> Unit,
    onSetAllowWrites: (Boolean) -> Unit,
    onRunQuery: () -> Unit,
    onChooseSqlImport: () -> Unit,
    onUpdateImportTargetName: (String) -> Unit,
    onSetImportReplace: (Boolean) -> Unit,
    onConfirmSqlImport: () -> Unit,
    onDismissSqlImport: () -> Unit,
    onRequestRestoreBackup: (SqliteBackupEntry) -> Unit,
    onConfirmRestoreBackup: () -> Unit,
    onDismissRestoreBackup: () -> Unit,
    onCancelOperation: () -> Unit,
) {
    BackHandler(onBack = onBack)
    var showWriteConfirmDialog by remember { mutableStateOf(false) }

    if (showWriteConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showWriteConfirmDialog = false },
            title = { Text("Enable SQLite writes?") },
            text = {
                Text(
                    "Write mode allows CREATE, INSERT, UPDATE, DELETE, and transactions against " +
                        "${state.selectedDatabase ?: "this database"}. Queries remain restricted to " +
                        "this project database file.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showWriteConfirmDialog = false
                        onSetAllowWrites(true)
                    },
                ) {
                    Text("Enable writes", color = LinkoraTheme.colors.brand)
                }
            },
            dismissButton = {
                TextButton(onClick = { showWriteConfirmDialog = false }) {
                    Text("Keep read-only", color = LinkoraTheme.colors.textPrimary)
                }
            },
        )
    }

    state.pendingImport?.let { pending ->
        AlertDialog(
            onDismissRequest = onDismissSqlImport,
            title = {
                Text(
                    if (pending.isBinaryFile) {
                        if (pending.willOverwriteExisting) "Overwrite SQLite database?" else "Import SQLite database?"
                    } else {
                        "Import SQL dump?"
                    },
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (pending.isBinaryFile) {
                        Text(
                            "Validate and import ${pending.fileName} into this project using SQLite's " +
                                "online backup engine.",
                        )
                        OutlinedTextField(
                            value = pending.targetDatabaseName,
                            onValueChange = onUpdateImportTargetName,
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("Target database (e.g. app.db)") },
                        )
                        if (pending.willOverwriteExisting) {
                            Text(
                                text = "An existing database has this name. Linkora will create and verify " +
                                    "a recoverable SQLite backup before overwriting it.",
                                color = LinkoraTheme.colors.brand,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    } else {
                        Text(
                            "Import ${pending.fileName} into ${state.selectedDatabase ?: "this database"}? " +
                                "The import runs inside a single transaction so any error rolls back cleanly.",
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSetImportReplace(!pending.replaceExisting) },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = pending.replaceExisting,
                                onCheckedChange = onSetImportReplace,
                            )
                            Text(
                                text = "Replace existing tables (saves a verified backup first)",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = onConfirmSqlImport,
                    enabled = !pending.isBinaryFile || pending.targetDatabaseName.isNotBlank(),
                ) {
                    Text(
                        if (pending.isBinaryFile && pending.willOverwriteExisting) "Backup & overwrite" else "Import",
                        color = LinkoraTheme.colors.brand,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissSqlImport) {
                    Text("Cancel", color = LinkoraTheme.colors.textPrimary)
                }
            },
        )
    }

    state.pendingRestoreBackup?.let { backup ->
        AlertDialog(
            onDismissRequest = onDismissRestoreBackup,
            title = { Text("Restore verified backup?") },
            text = {
                Text(
                    "Restore ${backup.name} into ${state.selectedDatabase ?: "this database"}? " +
                        "SQLite will verify backup integrity first and restore safely through its online backup engine.",
                )
            },
            confirmButton = {
                TextButton(onClick = onConfirmRestoreBackup) {
                    Text("Restore", color = LinkoraTheme.colors.brand)
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissRestoreBackup) {
                    Text("Cancel", color = LinkoraTheme.colors.textPrimary)
                }
            },
        )
    }

    Scaffold(
        containerColor = top.linkora.mobile.ui.theme.LinkoraTheme.colors.canvas,
        topBar = {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = LinkoraTheme.colors.surface,
                border = BorderStroke(1.dp, LinkoraTheme.colors.border),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    androidx.compose.material3.IconButton(onClick = onBack) {
                        androidx.compose.material3.Icon(
                            androidx.compose.material.icons.Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                        )
                    }
                    Column(modifier = Modifier.padding(start = 6.dp).weight(1f)) {
                        Text(
                            text = "SQLite",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = state.projectName.ifBlank { "Project storage" },
                            color = LinkoraTheme.colors.textSecondary,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (state.isPackReady) {
                        androidx.compose.material3.IconButton(
                            onClick = onChooseSqlImport,
                            enabled = !state.isLoading,
                        ) {
                            androidx.compose.material3.Icon(
                                androidx.compose.material.icons.Icons.Rounded.UploadFile,
                                contentDescription = "Import",
                            )
                        }
                        androidx.compose.material3.IconButton(
                            onClick = onRefresh,
                            enabled = !state.isLoading,
                        ) {
                            androidx.compose.material3.Icon(
                                androidx.compose.material.icons.Icons.Rounded.Refresh,
                                contentDescription = "Refresh",
                            )
                        }
                    }
                }
            }
        },
    ) { scaffoldPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(scaffoldPadding)
                .navigationBarsPadding(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {

            if (state.isLoading) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LinearProgressIndicator(
                            modifier = Modifier.weight(1f),
                            color = LinkoraTheme.colors.brand,
                            trackColor = LinkoraTheme.colors.border,
                        )
                        SqliteActionButton(
                            label = "Cancel",
                            onClick = onCancelOperation,
                            primary = false,
                        )
                    }
                }
            }

            if (!state.isPackReady) {
                item {
                    SqlitePackStatusCard(
                        inspection = state.packInspection,
                        onOpenRuntimeManager = onOpenRuntimeManager,
                        onRefresh = onRefresh,
                        isLoading = state.isLoading,
                    )
                }
            } else {
                item {
                    SqliteDatabaseSelectorCard(
                        databases = state.databases,
                        selectedDatabase = state.selectedDatabase,
                        newDatabaseName = state.newDatabaseName,
                        isLoading = state.isLoading,
                        onSelectDatabase = onSelectDatabase,
                        onUpdateNewDatabaseName = onUpdateNewDatabaseName,
                        onCreateDatabase = onCreateDatabase,
                        onChooseImport = onChooseSqlImport,
                        onRefresh = onRefresh,
                    )
                }

                state.error?.let { error ->
                    item { SqliteNotice(error, error = true) }
                }
                state.message?.let { message ->
                    item { SqliteNotice(message, error = false) }
                }

                if (state.selectedDatabase != null) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            SqliteActionButton(
                                label = "Tables",
                                onClick = { onSetTab(SqliteExplorerTab.Tables) },
                                modifier = Modifier.weight(1f),
                                primary = state.tab == SqliteExplorerTab.Tables,
                            )
                            SqliteActionButton(
                                label = "SQL",
                                onClick = { onSetTab(SqliteExplorerTab.Sql) },
                                modifier = Modifier.weight(1f),
                                primary = state.tab == SqliteExplorerTab.Sql,
                            )
                            SqliteActionButton(
                                label = "Import",
                                onClick = onChooseSqlImport,
                                enabled = !state.isLoading,
                                primary = false,
                            )
                        }
                    }

                    when (state.tab) {
                        SqliteExplorerTab.Tables -> {
                            if (state.selectedTable == null) {
                                item {
                                    Text(
                                        text = "Tables in ${state.selectedDatabase}",
                                        style = MaterialTheme.typography.titleLarge,
                                    )
                                }
                                if (!state.isLoading && state.tables.isEmpty()) {
                                    item {
                                        SqliteEmptyCard(
                                            title = "No tables yet",
                                            body = "Open the SQL tab to create tables or inspect schema details.",
                                        )
                                    }
                                }
                                items(state.tables, key = { "${it.type}:${it.name}" }) { table ->
                                    SqliteTableRow(
                                        table = table,
                                        onClick = { onSelectTable(table.name) },
                                    )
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
                                        SqliteActionButton("All tables", onShowAllTables, primary = false)
                                    }
                                }
                                state.tablePreview?.let { preview ->
                                    item {
                                        SqliteResultGrid(
                                            columns = preview.columns.map { col ->
                                                if (col.type.isBlank()) col.name else "${col.name} (${col.type})"
                                            },
                                            rows = preview.rows,
                                            emptyText = "No rows in ${preview.tableName}.",
                                        )
                                    }
                                }
                            }
                        }

                        SqliteExplorerTab.Sql -> {
                            item {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    color = LinkoraTheme.colors.surface,
                                    shape = MaterialTheme.shapes.small,
                                    border = BorderStroke(
                                        1.dp,
                                        if (state.allowWrites) LinkoraTheme.colors.brand else LinkoraTheme.colors.border,
                                    ),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(14.dp),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = if (state.allowWrites) "Writes enabled" else "Read-only mode",
                                                color = if (state.allowWrites) LinkoraTheme.colors.brand else LinkoraTheme.colors.success,
                                                style = MaterialTheme.typography.titleSmall,
                                            )
                                            Text(
                                                text = if (state.allowWrites) {
                                                    "DDL, DML, and transactions are enabled for ${state.selectedDatabase}."
                                                } else {
                                                    "Default read-only protection. SELECT, WITH, EXPLAIN, and safe PRAGMA queries only."
                                                },
                                                modifier = Modifier.padding(top = 2.dp),
                                                color = LinkoraTheme.colors.textSecondary,
                                                style = MaterialTheme.typography.bodySmall,
                                            )
                                        }
                                        SqliteActionButton(
                                            label = if (state.allowWrites) "Switch read-only" else "Enable writes",
                                            onClick = {
                                                if (state.allowWrites) {
                                                    onSetAllowWrites(false)
                                                } else {
                                                    showWriteConfirmDialog = true
                                                }
                                            },
                                            enabled = !state.isLoading,
                                            primary = false,
                                        )
                                    }
                                }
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
                                SqliteActionButton(
                                    label = if (state.allowWrites) "Run SQL" else "Run read-only query",
                                    onClick = onRunQuery,
                                    modifier = Modifier.fillMaxWidth(),
                                    enabled = !state.isLoading,
                                )
                            }
                            state.queryResult?.let { result ->
                                item {
                                    SqliteResultGrid(
                                        columns = result.columns,
                                        rows = result.rows,
                                        emptyText = result.message,
                                    )
                                }
                            }
                        }
                    }
                    if (state.backups.isNotEmpty()) {
                        item {
                            SqliteBackupsCard(
                                backups = state.backups,
                                targetDatabase = state.selectedDatabase,
                                isLoading = state.isLoading,
                                onRestoreBackup = onRequestRestoreBackup,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SqlitePackStatusCard(
    inspection: RuntimePackInspection,
    onOpenRuntimeManager: () -> Unit,
    onRefresh: () -> Unit,
    isLoading: Boolean,
) {
    val heading = when (inspection.state) {
        RuntimePackState.Missing -> "SQLite is not installed"
        RuntimePackState.Invalid -> "SQLite failed verification"
        RuntimePackState.Incompatible -> "SQLite is unsupported on this device"
        RuntimePackState.Checking -> "Checking SQLite"
        RuntimePackState.Ready -> "SQLite ready"
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = LinkoraTheme.colors.surface,
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(
            1.dp,
            if (inspection.state == RuntimePackState.Invalid) LinkoraTheme.colors.brand else LinkoraTheme.colors.border,
        ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(heading, style = MaterialTheme.typography.titleMedium)
            Text(
                text = inspection.message,
                color = if (inspection.state == RuntimePackState.Invalid) LinkoraTheme.colors.brand else LinkoraTheme.colors.textSecondary,
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SqliteActionButton(
                    label = "Open runtimes",
                    onClick = onOpenRuntimeManager,
                    primary = true,
                )
                SqliteActionButton(
                    label = "Recheck",
                    onClick = onRefresh,
                    enabled = !isLoading,
                    primary = false,
                )
            }
        }
    }
}

@Composable
private fun SqliteDatabaseSelectorCard(
    databases: List<SqliteDatabaseEntry>,
    selectedDatabase: String?,
    newDatabaseName: String,
    isLoading: Boolean,
    onSelectDatabase: (String) -> Unit,
    onUpdateNewDatabaseName: (String) -> Unit,
    onCreateDatabase: () -> Unit,
    onChooseImport: () -> Unit,
    onRefresh: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = LinkoraTheme.colors.surface,
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(1.dp, LinkoraTheme.colors.border),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Project databases",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                )
                SqliteActionButton(
                    label = "Import",
                    onClick = onChooseImport,
                    enabled = !isLoading,
                    primary = false,
                )
                SqliteActionButton(
                    label = "Refresh",
                    onClick = onRefresh,
                    enabled = !isLoading,
                    primary = false,
                )
            }

            if (databases.isEmpty()) {
                Text(
                    text = "No SQLite databases in this project yet. Create one below or import a .db/.sqlite file.",
                    color = LinkoraTheme.colors.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    databases.forEach { db ->
                        val selected = db.relativePath == selectedDatabase
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !isLoading) { onSelectDatabase(db.relativePath) },
                            color = if (selected) LinkoraTheme.colors.brand.copy(alpha = 0.08f) else LinkoraTheme.colors.surface,
                            shape = MaterialTheme.shapes.small,
                            border = BorderStroke(1.dp, if (selected) LinkoraTheme.colors.brand else LinkoraTheme.colors.border),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = db.relativePath,
                                    modifier = Modifier.weight(1f),
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = formatSqliteBytes(db.sizeBytes),
                                    color = LinkoraTheme.colors.textSecondary,
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = LinkoraTheme.colors.border)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = newDatabaseName,
                    onValueChange = onUpdateNewDatabaseName,
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    label = { Text("New database (e.g. app.db)") },
                    enabled = !isLoading,
                )
                SqliteActionButton(
                    label = "Create",
                    onClick = onCreateDatabase,
                    enabled = !isLoading && newDatabaseName.isNotBlank(),
                    primary = true,
                )
            }
        }
    }
}

@Composable
private fun SqliteTableRow(table: SqliteTableInfo, onClick: () -> Unit) {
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
                text = table.type,
                color = LinkoraTheme.colors.textSecondary,
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

@Composable
private fun SqliteResultGrid(
    columns: List<String>,
    rows: List<List<String?>>,
    emptyText: String,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = LinkoraTheme.colors.surface,
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(1.dp, LinkoraTheme.colors.border),
    ) {
        if (columns.isEmpty()) {
            Text(
                text = emptyText,
                modifier = Modifier.padding(16.dp),
                color = LinkoraTheme.colors.textSecondary,
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
            ) {
                SqliteResultRow(values = columns, header = true)
                rows.forEach { row ->
                    HorizontalDivider(color = LinkoraTheme.colors.border)
                    SqliteResultRow(values = row.map { it ?: "NULL" }, header = false)
                }
                if (rows.isEmpty()) {
                    HorizontalDivider(color = LinkoraTheme.colors.border)
                    Text(
                        text = emptyText,
                        modifier = Modifier.padding(14.dp),
                        color = LinkoraTheme.colors.textSecondary,
                    )
                }
            }
        }
    }
}

@Composable
private fun SqliteResultRow(values: List<String>, header: Boolean) {
    Row {
        values.forEach { value ->
            Text(
                text = value,
                modifier = Modifier
                    .width(156.dp)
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
private fun SqliteEmptyCard(title: String, body: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = LinkoraTheme.colors.surface,
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(1.dp, LinkoraTheme.colors.border),
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(
                text = body,
                modifier = Modifier.padding(top = 5.dp),
                color = LinkoraTheme.colors.textSecondary,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun SqliteNotice(text: String, error: Boolean) {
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
private fun SqliteActionButton(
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

@Composable
private fun SqliteBackupsCard(
    backups: List<SqliteBackupEntry>,
    targetDatabase: String,
    isLoading: Boolean,
    onRestoreBackup: (SqliteBackupEntry) -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = LinkoraTheme.colors.surface,
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(1.dp, LinkoraTheme.colors.border),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Verified backups", style = MaterialTheme.typography.titleMedium)
            Text(
                text = "Consistent SQLite backups saved before overwrite or replace. Restores apply to $targetDatabase.",
                color = LinkoraTheme.colors.textSecondary,
                style = MaterialTheme.typography.bodySmall,
            )
            backups.take(6).forEach { backup ->
                HorizontalDivider(color = LinkoraTheme.colors.border)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = backup.name,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = formatSqliteBytes(backup.sizeBytes),
                            color = LinkoraTheme.colors.textSecondary,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                    SqliteActionButton(
                        label = "Restore",
                        onClick = { onRestoreBackup(backup) },
                        enabled = !isLoading,
                        primary = false,
                    )
                }
            }
        }
    }
}

private fun formatSqliteBytes(bytes: Long): String = when {
    bytes >= 1_048_576L -> "%.1f MB".format(bytes / 1_048_576.0)
    bytes >= 1_024L -> "%.1f KB".format(bytes / 1_024.0)
    else -> "$bytes B"
}
