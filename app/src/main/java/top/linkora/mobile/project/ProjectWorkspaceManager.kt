package top.linkora.mobile.project

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import org.json.JSONObject

class ProjectWorkspaceManager(private val context: Context) {
    private val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    fun restoreProject(): ProjectWorkspace {
        val kind = activeKind()
        val workspace = resolveWorkspace(kind)
        activateLocalOrigin(kind)
        return workspace
    }

    fun prepareProject(kind: ProjectKind): ProjectWorkspace {
        val definition = definitionFor(kind)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            exportToDownloads(definition)
        } else {
            exportToAppDocuments(definition)
        }

        val workspace = resolveWorkspace(kind)
        // Commit the selection only after the target workspace has passed its
        // entry-point and access checks. A failed activation must leave the
        // previously working project selected.
        preferences.edit().putString(ACTIVE_KIND_KEY, kind.id).apply()
        activateLocalOrigin(kind)
        return workspace
    }

    /** Re-reads the active project without exporting files or changing services. */
    fun inspectActiveProject(): ProjectWorkspace = resolveWorkspace(activeKind())

    private fun resolveWorkspace(kind: ProjectKind): ProjectWorkspace {
        val definition = definitionFor(kind)
        return panelSourceDirectory(kind).takeIf { panelSourceEnabled(kind) }?.let { directory ->
            buildDirectoryWorkspace(directory, kind)
        } ?: selectedTreeUri(kind)?.let { uri ->
            runCatching { buildTreeWorkspace(uri, kind) }.getOrElse {
                clearSelectedTree(kind)
                null
            }
        } ?: starterWorkspace(definition)
    }

    fun selectProjectTree(uri: Uri): ProjectWorkspace {
        require(uri.scheme == "content") { "Choose a folder from Android Files." }
        val kind = activeKind()
        preferences.edit()
            .remove(launchCommandKey(kind))
            .putBoolean(panelSourceKey(kind), false)
            .apply()
        val workspace = buildTreeWorkspace(uri, kind)
        preferences.edit().putString(selectedTreeKey(kind), uri.toString()).apply()
        activateLocalOrigin(kind)
        return workspace
    }

    /** Writes one bounded source file uploaded through the phone-hosted panel. */
    @Synchronized
    fun writePanelProjectFile(
        kind: ProjectKind,
        relativePath: String,
        contents: ByteArray,
        resetProject: Boolean = false,
    ): ProjectWorkspace {
        require(contents.size <= MAX_PANEL_FILE_BYTES) {
            "Each uploaded source file must be 128 KB or smaller."
        }
        val segments = relativePath
            .replace('\\', '/')
            .trim('/')
            .split('/')
        require(segments.isNotEmpty() && segments.size <= MAX_TREE_DEPTH) {
            "The uploaded file path is invalid."
        }

        val root = panelSourceDirectory(kind)
        if (resetProject && root.exists()) {
            check(root.deleteRecursively()) { "The previous uploaded project could not be cleared." }
        }
        root.apply {
            check(mkdirs() || isDirectory) { "The phone could not create the project workspace." }
        }
        val guard = ProjectImportGuard(root)
        var parent = root
        segments.dropLast(1).forEach { segment ->
            parent = guard.resolveChild(parent, segment)
        }
        val destination = guard.resolveChild(parent, segments.last())
        check(!destination.isDirectory) {
            "A project folder cannot be replaced with an uploaded file."
        }

        val usage = panelProjectUsage(root)
        val newEntries = segments.indices.count { index ->
            File(root, segments.take(index + 1).joinToString(File.separator)).let { !it.exists() }
        }
        require(usage.entries + newEntries <= MAX_PANEL_PROJECT_ENTRIES) {
            "The uploaded project contains too many files and folders."
        }
        val replacedBytes = destination.takeIf(File::isFile)?.length() ?: 0L
        require(usage.bytes - replacedBytes + contents.size <= MAX_PANEL_PROJECT_BYTES) {
            "The uploaded project exceeds the 1 GB project limit."
        }

        segments.dropLast(1).fold(root) { directory, segment ->
            File(directory, segment).also { child ->
                check(child.mkdirs() || child.isDirectory) {
                    "The phone could not create a project folder."
                }
            }
        }
        val temporary = File.createTempFile(".linkora-panel-", ".tmp", parent)
        try {
            ByteArrayInputStream(contents).use { input ->
                guard.copyFile(input, temporary, contents.size.toLong(), relativePath)
            }
            Files.move(temporary.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temporary.delete()
        }

        clearSelectedTree(kind)
        preferences.edit().apply {
            putBoolean(panelSourceKey(kind), true)
            if (resetProject) remove(launchCommandKey(kind))
        }.apply()
        return buildDirectoryWorkspace(root, kind, validateEntryPoint = false)
    }

    /** Validates a completed panel upload before making it the active project. */
    @Synchronized
    fun finalizePanelProject(kind: ProjectKind): ProjectWorkspace {
        check(panelSourceEnabled(kind)) { "Upload the project files before activating it." }
        val workspace = buildDirectoryWorkspace(
            panelSourceDirectory(kind),
            kind,
            validateEntryPoint = true,
        )
        preferences.edit().putString(ACTIVE_KIND_KEY, kind.id).apply()
        ProjectWorkspaceChanges.notifyChanged(kind)
        return workspace
    }

    @Synchronized
    fun renameProject(kind: ProjectKind, value: String): ProjectWorkspace {
        val name = value.trim().replace(Regex("\\s+"), " ")
        require(name.length in 1..48 && name.none(Char::isISOControl)) {
            "Use a project name between 1 and 48 characters."
        }
        preferences.edit().putString(projectNameKey(kind), name).apply()
        val workspace = panelSourceDirectory(kind).takeIf { panelSourceEnabled(kind) }?.let { directory ->
            buildDirectoryWorkspace(directory, kind)
        } ?: selectedTreeUri(kind)?.let { uri ->
            buildTreeWorkspace(uri, kind)
        } ?: starterWorkspace(definitionFor(kind))
        ProjectWorkspaceChanges.notifyChanged(kind)
        return workspace
    }

    fun activeKind(): ProjectKind = ProjectKind.fromId(
        preferences.getString(ACTIVE_KIND_KEY, ProjectKind.Static.id),
    )

    /**
     * Purely inspects all configured workspaces without exporting starter files
     * or starting services. Safe for headless status reads.
     */
    fun inspectAllWorkspaces(): List<InspectedProjectWorkspace> {
        val active = activeKind()
        return ProjectKind.entries.map { kind ->
            val definition = definitionFor(kind)
            val panelDirectory = panelSourceDirectory(kind).takeIf { panelSourceEnabled(kind) }
            val treeUri = selectedTreeUri(kind)
            val storageBytes = existingRuntimeProjectDirectory(kind)?.let(::directorySizeBytes)
                ?: panelDirectory?.let(::directorySizeBytes)
            if (panelDirectory != null) {
                runCatching {
                    InspectedProjectWorkspace(
                        workspace = buildDirectoryWorkspace(panelDirectory, kind, validateEntryPoint = false),
                        isActive = kind == active,
                        storageBytes = storageBytes,
                        available = true,
                    )
                }.getOrElse { error ->
                    InspectedProjectWorkspace(
                        workspace = starterWorkspace(definition).copy(
                            name = customProjectName(
                                kind,
                                "Panel ${kind.id.replaceFirstChar(Char::uppercase)} Project",
                            ),
                            visibleLocation = "Linkora private storage",
                            isStarter = false,
                        ),
                        isActive = kind == active,
                        storageBytes = storageBytes,
                        available = false,
                        unavailableReason = error.message ?: "The uploaded project is unavailable.",
                    )
                }
            } else if (treeUri != null) {
                runCatching {
                    val workspace = buildTreeWorkspace(treeUri, kind)
                    InspectedProjectWorkspace(
                        workspace = workspace,
                        isActive = kind == active,
                        storageBytes = storageBytes,
                        available = true,
                    )
                }.getOrElse { error ->
                    InspectedProjectWorkspace(
                        workspace = starterWorkspace(definition).copy(
                            name = customProjectName(
                                kind,
                                "${definition.displayName} (folder unavailable)",
                            ),
                            visibleLocation = treeLocation(treeUri),
                            isStarter = false,
                        ),
                        isActive = kind == active,
                        storageBytes = storageBytes,
                        available = false,
                        unavailableReason = error.message ?: "Selected folder is no longer accessible.",
                    )
                }
            } else {
                InspectedProjectWorkspace(
                    workspace = starterWorkspace(definition),
                    isActive = kind == active,
                    storageBytes = storageBytes,
                    available = true,
                )
            }
        }
    }

    /**
     * Returns the authorized app-private directory for SQLite databases scoped
     * to [kind]. Non-destructive: does not create directories or modify project
     * files.
     */
    fun sqliteWorkspaceDirectory(kind: ProjectKind): File {
        if (panelSourceEnabled(kind)) {
            return panelSourceDirectory(kind)
        }
        return when (kind) {
            ProjectKind.Node -> File(
                context.filesDir,
                "$NODE_RUNTIME_PROJECT_ROOT/${runtimeProjectStorageId(ProjectKind.Node)}",
            )
            ProjectKind.Php -> File(
                context.filesDir,
                "$PHP_RUNTIME_PROJECT_ROOT/${runtimeProjectStorageId(ProjectKind.Php)}",
            )
            ProjectKind.Static -> File(
                context.filesDir,
                "$SQLITE_PROJECT_ROOT/${kind.id}/${projectStorageId(kind)}",
            )
        }
    }

    /** Returns the user-visible display name for [kind] without mutating project state. */
    fun sqliteProjectName(kind: ProjectKind): String {
        val definition = definitionFor(kind)
        return when {
            panelSourceEnabled(kind) -> customProjectName(
                kind,
                "Panel ${kind.id.replaceFirstChar(Char::uppercase)} Project",
            )
            else -> customProjectName(kind, definition.displayName)
        }
    }

    private fun projectStorageId(kind: ProjectKind): String =
        sha256Prefix(projectSourceKey(kind))

    private fun runtimeProjectStorageId(kind: ProjectKind): String {
        val sourceKey = selectedTreeUri(kind)?.toString() ?: "linkora-${kind.id}-starter"
        return sha256Prefix(sourceKey)
    }

    private fun sha256Prefix(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray())
        .joinToString(separator = "") { byte -> "%02x".format(byte.toInt() and 0xff) }
        .take(24)

    private fun existingRuntimeProjectDirectory(kind: ProjectKind): File? = when (kind) {
        ProjectKind.Static -> null
        ProjectKind.Node -> {
            val sourceKey = projectSourceKey(ProjectKind.Node)
            val projectId = MessageDigest.getInstance("SHA-256")
                .digest(sourceKey.toByteArray())
                .joinToString(separator = "") { byte -> "%02x".format(byte.toInt() and 0xff) }
                .take(24)
            File(context.filesDir, "$NODE_RUNTIME_PROJECT_ROOT/$projectId").takeIf(File::isDirectory)
        }
        ProjectKind.Php -> {
            val sourceKey = projectSourceKey(ProjectKind.Php)
            val projectId = MessageDigest.getInstance("SHA-256")
                .digest(sourceKey.toByteArray())
                .joinToString(separator = "") { byte -> "%02x".format(byte.toInt() and 0xff) }
                .take(24)
            File(context.filesDir, "$PHP_RUNTIME_PROJECT_ROOT/$projectId").takeIf(File::isDirectory)
        }
    }

    private fun directorySizeBytes(root: File): Long {
        var total = 0L
        var visited = 0
        fun walk(file: File) {
            if (visited >= 5_000) return
            visited += 1
            if (file.isFile) {
                total += file.length()
            } else if (file.isDirectory) {
                file.listFiles()?.forEach(::walk)
            }
        }
        walk(root)
        return total
    }

    private fun panelProjectUsage(root: File): PanelProjectUsage {
        var entries = 0
        var bytes = 0L
        root.walkTopDown().drop(1).take(MAX_PANEL_PROJECT_ENTRIES + 1).forEach { file ->
            entries += 1
            require(entries <= MAX_PANEL_PROJECT_ENTRIES) {
                "The uploaded project contains too many files and folders."
            }
            if (file.isFile) bytes += file.length()
        }
        return PanelProjectUsage(entries = entries, bytes = bytes)
    }

    fun updateLaunchCommand(value: String): ProjectWorkspace {
        val kind = activeKind()
        require(kind != ProjectKind.Static) { "Static projects do not use a start command." }
        val command = ProjectCommandParser.parse(value, kind).display()
        preferences.edit().putString(launchCommandKey(kind), command).apply()
        return prepareProject(kind)
    }

    fun prepareNodeLaunch(): NodeLaunchConfig {
        check(activeKind() == ProjectKind.Node) { "Choose a Node.js project first." }
        val runtimeDirectory = nodeRuntimeProjectDirectory().apply {
            check(mkdirs() || isDirectory) {
                "The private Node.js workspace could not be created."
            }
        }

        val panelDirectory = panelSourceDirectory(ProjectKind.Node).takeIf {
            panelSourceEnabled(ProjectKind.Node)
        }
        val selectedTree = selectedTreeUri(ProjectKind.Node)
        val importedFiles = if (panelDirectory != null) {
            copyDirectory(panelDirectory, runtimeDirectory)
        } else if (selectedTree != null) {
            val rootId = DocumentsContract.getTreeDocumentId(selectedTree)
            val importGuard = ProjectImportGuard(runtimeDirectory)
            buildSet {
                copyTree(
                    treeUri = selectedTree,
                    parentId = rootId,
                    destination = runtimeDirectory,
                    depth = 0,
                    relativeParent = "",
                    importedFiles = this,
                    importGuard = importGuard,
                )
            }
        } else {
            copyStarterToRuntime(NODE_DEFINITION, runtimeDirectory)
        }
        updateImportedSourceManifest(runtimeDirectory, importedFiles)

        val inspection = inspectNodeDirectory(runtimeDirectory)
        val command = ProjectCommandParser.parse(
            storedLaunchCommand(ProjectKind.Node) ?: inspection.defaultCommand,
            ProjectKind.Node,
        )
        return NodeLaunchConfig(
            projectDirectory = runtimeDirectory,
            command = command,
        )
    }

    fun preparePhpLaunch(): PhpLaunchConfig {
        check(activeKind() == ProjectKind.Php) { "Choose a PHP project first." }
        val runtimeDirectory = phpRuntimeProjectDirectory().apply {
            check(mkdirs() || isDirectory) {
                "The private PHP workspace could not be created."
            }
        }

        val panelDirectory = panelSourceDirectory(ProjectKind.Php).takeIf {
            panelSourceEnabled(ProjectKind.Php)
        }
        val selectedTree = selectedTreeUri(ProjectKind.Php)
        val importedFiles = if (panelDirectory != null) {
            copyDirectory(panelDirectory, runtimeDirectory)
        } else if (selectedTree != null) {
            val rootId = DocumentsContract.getTreeDocumentId(selectedTree)
            val importGuard = ProjectImportGuard(runtimeDirectory)
            buildSet {
                copyTree(
                    treeUri = selectedTree,
                    parentId = rootId,
                    destination = runtimeDirectory,
                    depth = 0,
                    relativeParent = "",
                    importedFiles = this,
                    importGuard = importGuard,
                )
            }
        } else {
            copyStarterToRuntime(PHP_DEFINITION, runtimeDirectory)
        }
        updateImportedSourceManifest(runtimeDirectory, importedFiles)

        val hasIndex = File(runtimeDirectory, PHP_ENTRY_POINT).isFile
        val hasArtisan = File(runtimeDirectory, "artisan").isFile &&
            File(runtimeDirectory, "public/index.php").isFile
        check(hasIndex || hasArtisan) { "No runnable PHP entry point was found after project sync." }
        val defaultCommand = if (hasArtisan) PHP_ARTISAN_COMMAND else PHP_SERVER_COMMAND
        val command = ProjectCommandParser.parse(
            storedLaunchCommand(ProjectKind.Php) ?: defaultCommand,
            ProjectKind.Php,
        )
        return PhpLaunchConfig(
            projectDirectory = runtimeDirectory,
            command = command,
        )
    }

    fun openProjectFile(requestPath: String): ProjectFile? {
        val safePath = requestPath
            .replace('\\', '/')
            .trimStart('/')
            .ifBlank { "index.html" }
        if (safePath.split('/').any { it.isBlank() || it == "." || it == ".." }) {
            return null
        }

        if (activeKind() == ProjectKind.Static && panelSourceEnabled(ProjectKind.Static)) {
            return openDirectoryFile(panelSourceDirectory(ProjectKind.Static), safePath)
        }

        selectedTreeUri(ProjectKind.Static)?.let { treeUri ->
            return runCatching { openTreeFile(treeUri, safePath) }.getOrNull()
        }

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            openDownloadFile(safePath)
        } else {
            openLegacyFile(safePath)
        }
    }

    private fun activateLocalOrigin(kind: ProjectKind) {
        if (kind == ProjectKind.Static) {
            ProjectServerService.start(context)
        } else {
            context.stopService(Intent(context, ProjectServerService::class.java))
        }
    }

    private fun starterWorkspace(definition: ProjectDefinition): ProjectWorkspace {
        val inspection = when (definition.kind) {
            ProjectKind.Node -> NodeInspection(
                entryPoint = "server.js",
                commands = listOf("npm start", "node server.js"),
                defaultCommand = "npm start",
                hasDependencies = false,
                sqliteCompatibilityDrivers = emptyList(),
            )
            else -> null
        }
        return ProjectWorkspace(
            name = customProjectName(definition.kind, definition.displayName),
            visibleLocation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                "Download/LinkoraProjects/${definition.slug}"
            } else {
                legacyProjectDirectory(definition).absolutePath
            },
            files = definition.files,
            localUrl = LOCAL_URL,
            isStarter = true,
            kind = definition.kind,
            entryPoint = inspection?.entryPoint ?: if (definition.kind == ProjectKind.Php) {
                PHP_ENTRY_POINT
            } else {
                null
            },
            launchCommand = when (definition.kind) {
                ProjectKind.Node -> storedLaunchCommand(definition.kind)
                    ?: inspection?.defaultCommand
                ProjectKind.Php -> storedLaunchCommand(definition.kind) ?: PHP_SERVER_COMMAND
                ProjectKind.Static -> null
            },
            availableCommands = when (definition.kind) {
                ProjectKind.Node -> inspection?.commands.orEmpty()
                ProjectKind.Php -> listOf(PHP_SERVER_COMMAND)
                ProjectKind.Static -> emptyList()
            },
            hasDependencies = inspection?.hasDependencies ?: false,
            sqliteCompatibilityDrivers = inspection?.sqliteCompatibilityDrivers.orEmpty(),
        )
    }

    private fun selectedTreeUri(kind: ProjectKind): Uri? {
        val stored = preferences.getString(selectedTreeKey(kind), null)
            ?: if (kind == ProjectKind.Static) {
                preferences.getString(LEGACY_SELECTED_TREE_KEY, null)
            } else {
                null
            }
        return stored?.let(Uri::parse)
    }

    private fun selectedTreeKey(kind: ProjectKind) = "selected_tree_uri_${kind.id}"

    private fun panelSourceKey(kind: ProjectKind) = "panel_source_${kind.id}"

    private fun panelSourceEnabled(kind: ProjectKind): Boolean =
        preferences.getBoolean(panelSourceKey(kind), false) && panelSourceDirectory(kind).isDirectory

    private fun panelSourceDirectory(kind: ProjectKind): File =
        File(context.filesDir, "$PANEL_PROJECT_ROOT/${kind.id}")

    private fun projectNameKey(kind: ProjectKind) = "project_name_${kind.id}"

    private fun customProjectName(kind: ProjectKind, fallback: String): String = (
        preferences.getString(projectNameKey(kind), null)
            ?: preferences.getString("panel_project_name_${kind.id}", null)
        )?.takeIf(String::isNotBlank) ?: fallback

    private fun projectSourceKey(kind: ProjectKind): String = when {
        panelSourceEnabled(kind) -> "linkora-panel-${kind.id}"
        else -> selectedTreeUri(kind)?.toString() ?: "linkora-${kind.id}-starter"
    }

    private fun launchCommandKey(kind: ProjectKind) = "launch_command_${kind.id}"

    private fun storedLaunchCommand(kind: ProjectKind): String? = preferences
        .getString(launchCommandKey(kind), null)
        ?.takeIf(String::isNotBlank)

    private fun clearSelectedTree(kind: ProjectKind) {
        preferences.edit()
            .remove(selectedTreeKey(kind))
            .apply {
                if (kind == ProjectKind.Static) remove(LEGACY_SELECTED_TREE_KEY)
            }
            .apply()
    }

    private fun buildTreeWorkspace(treeUri: Uri, kind: ProjectKind): ProjectWorkspace {
        val rootId = DocumentsContract.getTreeDocumentId(treeUri)
        val root = queryDocument(
            DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId),
        ) ?: error("The selected project folder is no longer available.")
        check(root.mimeType == DocumentsContract.Document.MIME_TYPE_DIR) {
            "Choose a project folder, not a single file."
        }

        val children = queryChildren(treeUri, root.id)
        val nodeInspection = when (kind) {
            ProjectKind.Static -> {
                check(children.any { it.name == "index.html" && !it.isDirectory }) {
                    "Choose a folder containing an index.html file."
                }
                null
            }

            ProjectKind.Node -> inspectNodeTree(treeUri)

            ProjectKind.Php -> {
                val hasIndex = children.any { it.name == PHP_ENTRY_POINT && !it.isDirectory }
                val hasArtisan = children.any { it.name == "artisan" && !it.isDirectory } &&
                    treeFileExists(treeUri, "public/index.php")
                check(hasIndex || hasArtisan) {
                    "Choose a PHP folder containing index.php or a Laravel artisan project."
                }
                null
            }
        }

        return ProjectWorkspace(
            name = customProjectName(kind, root.name.ifBlank { "Local project" }),
            visibleLocation = treeLocation(treeUri),
            files = children
                .sortedWith(compareBy<DocumentEntry>({ !it.isDirectory }, { it.name.lowercase() }))
                .take(MAX_VISIBLE_FILES)
                .map { if (it.isDirectory) "${it.name}/" else it.name },
            localUrl = LOCAL_URL,
            isStarter = false,
            kind = kind,
            entryPoint = nodeInspection?.entryPoint ?: if (kind == ProjectKind.Php) {
                PHP_ENTRY_POINT
            } else {
                null
            },
            launchCommand = when (kind) {
                ProjectKind.Node -> storedLaunchCommand(kind) ?: nodeInspection?.defaultCommand
                ProjectKind.Php -> storedLaunchCommand(kind) ?: if (
                    children.any { it.name == "artisan" && !it.isDirectory }
                ) {
                    PHP_ARTISAN_COMMAND
                } else {
                    PHP_SERVER_COMMAND
                }
                ProjectKind.Static -> null
            },
            availableCommands = when (kind) {
                ProjectKind.Node -> nodeInspection?.commands.orEmpty()
                ProjectKind.Php -> buildList {
                    add(PHP_SERVER_COMMAND)
                    if (children.any { it.name == "artisan" && !it.isDirectory }) {
                        add(PHP_ARTISAN_COMMAND)
                    }
                }
                ProjectKind.Static -> emptyList()
            },
            hasDependencies = nodeInspection?.hasDependencies ?: false,
            sqliteCompatibilityDrivers = nodeInspection?.sqliteCompatibilityDrivers.orEmpty(),
        )
    }

    private fun buildDirectoryWorkspace(
        directory: File,
        kind: ProjectKind,
        validateEntryPoint: Boolean = true,
    ): ProjectWorkspace {
        val root = directory.canonicalFile
        check(root.isDirectory) { "The uploaded project folder is unavailable." }
        val children = root.listFiles().orEmpty()
        val nodeInspection = if (kind == ProjectKind.Node) {
            if (validateEntryPoint) inspectNodeDirectory(root) else runCatching { inspectNodeDirectory(root) }.getOrNull()
        } else {
            null
        }
        val hasPhpIndex = File(root, PHP_ENTRY_POINT).isFile
        val hasArtisan = File(root, "artisan").isFile && File(root, "public/index.php").isFile
        if (validateEntryPoint) {
            when (kind) {
                ProjectKind.Static -> check(File(root, "index.html").isFile) {
                    "Upload an index.html file before starting this static project."
                }
                ProjectKind.Php -> check(hasPhpIndex || hasArtisan) {
                    "Upload index.php or a Laravel artisan project before starting PHP."
                }
                ProjectKind.Node -> Unit
            }
        }
        return ProjectWorkspace(
            name = customProjectName(
                kind,
                "Panel ${kind.id.replaceFirstChar { it.uppercase() }} Project",
            ),
            visibleLocation = "Linkora private storage on this phone",
            files = children
                .sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
                .take(MAX_VISIBLE_FILES)
                .map { if (it.isDirectory) "${it.name}/" else it.name },
            localUrl = LOCAL_URL,
            isStarter = false,
            kind = kind,
            entryPoint = nodeInspection?.entryPoint ?: if (kind == ProjectKind.Php && hasPhpIndex) {
                PHP_ENTRY_POINT
            } else {
                null
            },
            launchCommand = when (kind) {
                ProjectKind.Node -> storedLaunchCommand(kind) ?: nodeInspection?.defaultCommand
                ProjectKind.Php -> storedLaunchCommand(kind) ?: if (hasArtisan) {
                    PHP_ARTISAN_COMMAND
                } else {
                    PHP_SERVER_COMMAND
                }
                ProjectKind.Static -> null
            },
            availableCommands = when (kind) {
                ProjectKind.Node -> nodeInspection?.commands.orEmpty()
                ProjectKind.Php -> buildList {
                    if (hasPhpIndex) add(PHP_SERVER_COMMAND)
                    if (hasArtisan) add(PHP_ARTISAN_COMMAND)
                }
                ProjectKind.Static -> emptyList()
            },
            hasDependencies = nodeInspection?.hasDependencies ?: false,
            sqliteCompatibilityDrivers = nodeInspection?.sqliteCompatibilityDrivers.orEmpty(),
        )
    }

    private fun inspectNodeTree(treeUri: Uri): NodeInspection {
        val manifest = readTreeText(treeUri, "package.json")?.let(::parseManifest)
        val candidates = buildList {
            manifest?.startEntry?.let(::add)
            manifest?.main?.let(::add)
            addAll(NODE_ENTRY_CANDIDATES)
        }
        val entryPoint = candidates
            .mapNotNull(::safeRelativePath)
            .distinct()
            .firstOrNull { treeFileExists(treeUri, it) }
        check(entryPoint != null || manifest?.scripts?.isNotEmpty() == true) {
                "Choose a Node.js folder containing package.json and a runnable " +
                    "script, server.js, index.js, app.js, .mjs, or .cjs entry file."
        }
        val commands = nodeCommands(manifest, entryPoint)
        return NodeInspection(
            entryPoint = entryPoint,
            commands = commands,
            defaultCommand = commands.first(),
            hasDependencies = manifest?.hasDependencies == true,
            sqliteCompatibilityDrivers = manifest?.sqliteCompatibilityDrivers.orEmpty(),
        )
    }

    private fun inspectNodeDirectory(directory: File): NodeInspection {
        val manifest = File(directory, "package.json")
            .takeIf(File::isFile)
            ?.readText()
            ?.let(::parseManifest)
        val candidates = buildList {
            manifest?.startEntry?.let(::add)
            manifest?.main?.let(::add)
            addAll(NODE_ENTRY_CANDIDATES)
        }
        val root = directory.canonicalFile
        val entryPoint = candidates
            .mapNotNull(::safeRelativePath)
            .distinct()
            .firstOrNull { candidate ->
                val file = File(root, candidate).canonicalFile
                file.isFile && file.path.startsWith("${root.path}${File.separator}")
            }
        check(entryPoint != null || manifest?.scripts?.isNotEmpty() == true) {
            "No runnable Node.js script or entry file was found after project sync."
        }
        val commands = nodeCommands(manifest, entryPoint)
        return NodeInspection(
            entryPoint = entryPoint,
            commands = commands,
            defaultCommand = commands.first(),
            hasDependencies = manifest?.hasDependencies == true,
            sqliteCompatibilityDrivers = manifest?.sqliteCompatibilityDrivers.orEmpty(),
        )
    }

    private fun parseManifest(contents: String): NodeManifest {
        val manifest = runCatching { JSONObject(contents) }
            .getOrElse { error("package.json is not valid JSON.") }
        val scriptsObject = manifest.optJSONObject("scripts")
        val scripts = scriptsObject?.keys()?.asSequence()
            ?.filter { it.isNotBlank() && it.none(Char::isWhitespace) }
            ?.toList()
            ?.sortedWith(compareBy<String> { it != "start" }.thenBy { it })
            .orEmpty()
        val startScript = scriptsObject?.optString("start")
        val startEntry = startScript
            ?.let { NODE_START_PATTERN.matchEntire(it)?.groupValues?.get(1) }
        val dependencyGroups = listOfNotNull(
            manifest.optJSONObject("dependencies"),
            manifest.optJSONObject("devDependencies"),
            manifest.optJSONObject("optionalDependencies"),
        )
        return NodeManifest(
            main = manifest.optString("main").takeIf(String::isNotBlank),
            startEntry = startEntry,
            scripts = scripts,
            hasDependencies = dependencyGroups.any { it.length() > 0 },
            sqliteCompatibilityDrivers = SQLITE_COMPATIBILITY_DRIVERS.filter { driver ->
                dependencyGroups.any { it.has(driver) }
            },
        )
    }

    private fun nodeCommands(manifest: NodeManifest?, entryPoint: String?): List<String> =
        buildList {
            manifest?.scripts.orEmpty().forEach { script ->
                add(if (script == "start") "npm start" else "npm run $script")
            }
            entryPoint?.let { path ->
                add(ProjectCommand(ProjectExecutable.Node, listOf(path)).display())
            }
        }.distinct()

    private fun safeRelativePath(path: String): String? {
        val normalized = path.replace('\\', '/').removePrefix("./")
        if (normalized.isBlank() || normalized.startsWith('/')) return null
        if (normalized.split('/').any { it.isBlank() || it == "." || it == ".." }) return null
        return normalized.takeIf {
            it.endsWith(".js", ignoreCase = true) ||
                it.endsWith(".mjs", ignoreCase = true) ||
                it.endsWith(".cjs", ignoreCase = true)
        }
    }

    private fun readTreeText(treeUri: Uri, path: String): String? =
        findTreeFile(treeUri, path)?.let { entry ->
            val documentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, entry.id)
            context.contentResolver.openInputStream(documentUri)?.bufferedReader()?.use { it.readText() }
        }

    private fun treeFileExists(treeUri: Uri, path: String): Boolean =
        findTreeFile(treeUri, path)?.isDirectory == false

    private fun findTreeFile(treeUri: Uri, path: String): DocumentEntry? {
        var parentId = DocumentsContract.getTreeDocumentId(treeUri)
        val segments = path.split('/')
        var selected: DocumentEntry? = null
        segments.forEachIndexed { index, segment ->
            val entry = queryChildren(treeUri, parentId).firstOrNull { it.name == segment }
                ?: return null
            selected = entry
            if (index < segments.lastIndex) {
                if (!entry.isDirectory) return null
                parentId = entry.id
            }
        }
        return selected
    }

    private fun openTreeFile(treeUri: Uri, path: String): ProjectFile? {
        val file = findTreeFile(treeUri, path)?.takeUnless(DocumentEntry::isDirectory) ?: return null
        val documentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, file.id)
        val stream = context.contentResolver.openInputStream(documentUri) ?: return null
        return ProjectFile(
            input = stream,
            length = file.size,
            mimeType = file.mimeType.takeUnless { it == "application/octet-stream" }
                ?: file.name.mimeType(),
        )
    }

    private fun openDirectoryFile(root: File, path: String): ProjectFile? {
        val canonicalRoot = root.canonicalFile
        val file = File(canonicalRoot, path).canonicalFile
        val inside = file.path.startsWith("${canonicalRoot.path}${File.separator}")
        if (!inside || !file.isFile) return null
        return ProjectFile(file.inputStream(), file.length(), file.name.mimeType())
    }

    private fun copyTree(
        treeUri: Uri,
        parentId: String,
        destination: File,
        depth: Int,
        relativeParent: String,
        importedFiles: MutableSet<String>,
        importGuard: ProjectImportGuard,
    ) {
        check(depth <= MAX_TREE_DEPTH) { "The project folder is nested too deeply." }
        importGuard.requireWorkspaceDirectory(destination)
        check(destination.mkdirs() || destination.isDirectory) {
            "The private runtime workspace could not be created."
        }
        queryChildren(treeUri, parentId).forEach { entry ->
            if (entry.name in IGNORED_NODE_DIRECTORIES) return@forEach
            val relativePath = if (relativeParent.isBlank()) {
                entry.name
            } else {
                "$relativeParent/${entry.name}"
            }
            val output = importGuard.resolveChild(destination, entry.name)
            if (entry.isDirectory) {
                if (output.isFile) check(output.delete()) {
                    "A previous project file could not be replaced with a directory."
                }
                copyTree(
                    treeUri = treeUri,
                    parentId = entry.id,
                    destination = output,
                    depth = depth + 1,
                    relativeParent = relativePath,
                    importedFiles = importedFiles,
                    importGuard = importGuard,
                )
            } else {
                if (output.isDirectory) check(output.deleteRecursively()) {
                    "A previous project directory could not be replaced with a file."
                }
                val documentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, entry.id)
                val temporary = File.createTempFile(".linkora-import-", ".tmp", destination)
                try {
                    checkNotNull(context.contentResolver.openInputStream(documentUri)).use { input ->
                        importGuard.copyFile(
                            input = input,
                            output = temporary,
                            declaredBytes = entry.size,
                            displayPath = relativePath,
                        )
                    }
                    Files.move(
                        temporary.toPath(),
                        output.toPath(),
                        StandardCopyOption.REPLACE_EXISTING,
                    )
                } finally {
                    temporary.delete()
                }
                importedFiles += relativePath
            }
        }
    }

    private fun copyStarterToRuntime(
        definition: ProjectDefinition,
        destination: File,
    ): Set<String> = buildSet {
        definition.files.forEach { relativePath ->
            val output = File(destination, relativePath)
            if (output.isDirectory) check(output.deleteRecursively()) {
                "A previous project directory could not be replaced with a starter file."
            }
            check(output.parentFile?.mkdirs() != false || output.parentFile?.isDirectory == true)
            val input = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val parent = relativePath.substringBeforeLast('/', "")
                val fileName = relativePath.substringAfterLast('/')
                val downloadPath = definition.downloadPath +
                    if (parent.isBlank()) "" else "$parent/"
                val uri = checkNotNull(findDownloadUri(fileName, downloadPath)) {
                    "The editable starter file $relativePath is missing from Downloads."
                }
                checkNotNull(context.contentResolver.openInputStream(uri))
            } else {
                File(legacyProjectDirectory(definition), relativePath).inputStream()
            }
            input.use { source ->
                output.outputStream().use { stream -> source.copyTo(stream) }
            }
            add(relativePath)
        }
    }

    private fun copyDirectory(source: File, destination: File): Set<String> {
        val guard = ProjectImportGuard(destination)
        val importedFiles = linkedSetOf<String>()

        fun copy(currentSource: File, currentDestination: File, relativeParent: String, depth: Int) {
            check(depth <= MAX_TREE_DEPTH) { "The project folder is nested too deeply." }
            guard.requireWorkspaceDirectory(currentDestination)
            check(currentDestination.mkdirs() || currentDestination.isDirectory) {
                "The private runtime workspace could not be created."
            }
            currentSource.listFiles().orEmpty().forEach { entry ->
                if (entry.name in IGNORED_NODE_DIRECTORIES) return@forEach
                val relativePath = if (relativeParent.isBlank()) entry.name else "$relativeParent/${entry.name}"
                val output = guard.resolveChild(currentDestination, entry.name)
                if (entry.isDirectory) {
                    if (output.isFile) check(output.delete()) {
                        "A previous project file could not be replaced with a directory."
                    }
                    copy(entry, output, relativePath, depth + 1)
                } else if (entry.isFile) {
                    if (output.isDirectory) check(output.deleteRecursively()) {
                        "A previous project directory could not be replaced with a file."
                    }
                    val temporary = File.createTempFile(".linkora-import-", ".tmp", currentDestination)
                    try {
                        entry.inputStream().use { input ->
                            guard.copyFile(input, temporary, entry.length(), relativePath)
                        }
                        Files.move(temporary.toPath(), output.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    } finally {
                        temporary.delete()
                    }
                    importedFiles += relativePath
                }
            }
        }

        copy(source.canonicalFile, destination.canonicalFile, "", 0)
        return importedFiles
    }

    private fun updateImportedSourceManifest(
        runtimeDirectory: File,
        importedFiles: Set<String>,
    ) {
        val metadataDirectory = File(runtimeDirectory, LINKORA_RUNTIME_DIRECTORY).apply {
            check(mkdirs() || isDirectory) { "Linkora runtime metadata could not be created." }
        }
        val manifest = File(metadataDirectory, IMPORTED_SOURCE_MANIFEST)
        val previousFiles = manifest
            .takeIf(File::isFile)
            ?.readLines()
            .orEmpty()
            .map(String::trim)
            .filter(String::isNotBlank)
            .toSet()
        val runtimeRoot = runtimeDirectory.canonicalFile

        (previousFiles - importedFiles).forEach { relativePath ->
            val staleFile = File(runtimeRoot, relativePath).canonicalFile
            val insideRuntime = staleFile.path.startsWith("${runtimeRoot.path}${File.separator}")
            if (insideRuntime && staleFile.isFile) {
                check(staleFile.delete()) { "A removed project source file could not be cleared." }
            }
        }

        manifest.writeText(
            importedFiles.sorted().joinToString(separator = "\n", postfix = "\n"),
        )
    }

    private fun nodeRuntimeProjectDirectory(): File {
        val sourceKey = selectedTreeUri(ProjectKind.Node)?.toString() ?: "linkora-node-starter"
        val projectId = MessageDigest.getInstance("SHA-256")
            .digest(sourceKey.toByteArray())
            .joinToString(separator = "") { byte -> "%02x".format(byte.toInt() and 0xff) }
            .take(24)
        val destination = File(context.filesDir, "$NODE_RUNTIME_PROJECT_ROOT/$projectId")
        migrateLegacyRuntime(destination)
        return destination
    }

    private fun phpRuntimeProjectDirectory(): File {
        val sourceKey = selectedTreeUri(ProjectKind.Php)?.toString() ?: "linkora-php-starter"
        val projectId = MessageDigest.getInstance("SHA-256")
            .digest(sourceKey.toByteArray())
            .joinToString(separator = "") { byte -> "%02x".format(byte.toInt() and 0xff) }
            .take(24)
        return File(context.filesDir, "$PHP_RUNTIME_PROJECT_ROOT/$projectId")
    }

    private fun migrateLegacyRuntime(destination: File) {
        if (preferences.getBoolean(LEGACY_RUNTIME_MIGRATED_KEY, false)) return
        val legacyDirectory = File(context.filesDir, LEGACY_NODE_RUNTIME_PROJECT_PATH)
        if (legacyDirectory.isDirectory && !destination.exists()) {
            val moved = legacyDirectory.renameTo(destination)
            if (!moved) {
                check(legacyDirectory.copyRecursively(destination, overwrite = true)) {
                    "The existing Node.js workspace could not be migrated."
                }
                check(legacyDirectory.deleteRecursively()) {
                    "The previous Node.js workspace could not be removed after migration."
                }
            }
        }
        preferences.edit().putBoolean(LEGACY_RUNTIME_MIGRATED_KEY, true).apply()
    }

    private fun queryDocument(documentUri: Uri): DocumentEntry? =
        context.contentResolver.query(documentUri, DOCUMENT_COLUMNS, null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            DocumentEntry(
                id = cursor.getString(0),
                name = cursor.getString(1).orEmpty(),
                mimeType = cursor.getString(2).orEmpty(),
                size = if (cursor.isNull(3)) -1L else cursor.getLong(3),
            )
        }

    private fun queryChildren(treeUri: Uri, parentId: String): List<DocumentEntry> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)
        return context.contentResolver.query(childrenUri, DOCUMENT_COLUMNS, null, null, null)
            ?.use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        add(
                            DocumentEntry(
                                id = cursor.getString(0),
                                name = cursor.getString(1).orEmpty(),
                                mimeType = cursor.getString(2).orEmpty(),
                                size = if (cursor.isNull(3)) -1L else cursor.getLong(3),
                            ),
                        )
                    }
                }
            }.orEmpty()
    }

    private fun treeLocation(treeUri: Uri): String {
        val documentId = DocumentsContract.getTreeDocumentId(treeUri)
        return when {
            documentId.startsWith("primary:") ->
                "Internal storage/${documentId.removePrefix("primary:")}"
            documentId.contains(':') -> documentId.substringAfter(':')
            else -> documentId
        }.trimEnd('/')
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun exportToDownloads(definition: ProjectDefinition) {
        definition.files.forEach { relativeFile ->
            val parent = relativeFile.substringBeforeLast('/', "")
            val fileName = relativeFile.substringAfterLast('/')
            val relativePath = definition.downloadPath + if (parent.isBlank()) "" else "$parent/"
            if (findDownloadUri(fileName, relativePath) != null) return@forEach
            val existingFile = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                relativePath.removePrefix(Environment.DIRECTORY_DOWNLOADS).trimStart('/') + fileName,
            )
            if (existingFile.exists() && existingFile.length() > 0L) return@forEach

            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, fileName.mimeType())
                put(MediaStore.Downloads.RELATIVE_PATH, relativePath)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = try {
                context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            } catch (error: IllegalStateException) {
                if (error.message?.contains("Failed to build unique file", ignoreCase = true) == true) {
                    return@forEach
                }
                throw error
            } ?: error("The starter project could not be created in Downloads.")

            try {
                context.assets.open("${definition.assetRoot}/$relativeFile").use { source ->
                    checkNotNull(context.contentResolver.openOutputStream(uri, "w")).use { output ->
                        source.copyTo(output)
                    }
                }
                context.contentResolver.update(
                    uri,
                    ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) },
                    null,
                    null,
                )
            } catch (error: Exception) {
                context.contentResolver.delete(uri, null, null)
                throw error
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun openDownloadFile(path: String): ProjectFile? {
        val parent = path.substringBeforeLast('/', "")
        val fileName = path.substringAfterLast('/')
        val relativePath = STATIC_DEFINITION.downloadPath + if (parent.isBlank()) "" else "$parent/"
        val uri = findDownloadUri(fileName, relativePath) ?: return null
        val descriptor = context.contentResolver.openAssetFileDescriptor(uri, "r") ?: return null
        val stream = context.contentResolver.openInputStream(uri) ?: run {
            descriptor.close()
            return null
        }
        return ProjectFile(
            input = object : FilterInputStream(stream) {
                override fun close() {
                    try {
                        super.close()
                    } finally {
                        descriptor.close()
                    }
                }
            },
            length = descriptor.length,
            mimeType = fileName.mimeType(),
        )
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun findDownloadUri(fileName: String, relativePath: String): Uri? =
        context.contentResolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Downloads._ID),
            "${MediaStore.Downloads.DISPLAY_NAME} = ? AND ${MediaStore.Downloads.RELATIVE_PATH} = ?",
            arrayOf(fileName, relativePath),
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                ContentUris.withAppendedId(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    cursor.getLong(0),
                )
            } else {
                null
            }
        }

    private fun exportToAppDocuments(definition: ProjectDefinition) {
        val directory = legacyProjectDirectory(definition).apply {
            check(mkdirs() || isDirectory) { "The project folder could not be created." }
        }
        definition.files.forEach { relativePath ->
            val destination = File(directory, relativePath)
            check(destination.parentFile?.mkdirs() != false || destination.parentFile?.isDirectory == true)
            if (!destination.exists()) {
                context.assets.open("${definition.assetRoot}/$relativePath").use { source ->
                    destination.outputStream().use { output -> source.copyTo(output) }
                }
            }
        }
    }

    private fun openLegacyFile(path: String): ProjectFile? {
        val root = legacyProjectDirectory(STATIC_DEFINITION).canonicalFile
        val file = File(root, path).canonicalFile
        if (!file.path.startsWith("${root.path}${File.separator}") || !file.isFile) return null
        return ProjectFile(
            input = file.inputStream(),
            length = file.length(),
            mimeType = file.name.mimeType(),
        )
    }

    private fun legacyProjectDirectory(definition: ProjectDefinition): File {
        val root = checkNotNull(context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS))
        return File(root, "LinkoraProjects/${definition.slug}")
    }

    private fun definitionFor(kind: ProjectKind): ProjectDefinition = when (kind) {
        ProjectKind.Static -> STATIC_DEFINITION
        ProjectKind.Node -> NODE_DEFINITION
        ProjectKind.Php -> PHP_DEFINITION
    }

    private fun String.mimeType(): String = when (substringAfterLast('.').lowercase()) {
        "html", "htm" -> "text/html; charset=utf-8"
        "css" -> "text/css; charset=utf-8"
        "js", "mjs", "cjs" -> "text/javascript; charset=utf-8"
        "json" -> "application/json; charset=utf-8"
        "php" -> "application/x-httpd-php"
        "svg" -> "image/svg+xml"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "ico" -> "image/x-icon"
        "txt" -> "text/plain; charset=utf-8"
        else -> "application/octet-stream"
    }

    companion object {
        const val LOCAL_PORT = 8787
        const val LOCAL_URL = "http://127.0.0.1:$LOCAL_PORT"

        private val STATIC_DEFINITION = ProjectDefinition(
            kind = ProjectKind.Static,
            slug = "linkora-starter",
            displayName = "Linkora Starter",
            assetRoot = "starter-site",
            files = listOf("index.html", "styles.css", "app.js", "linkora-mark.svg"),
        )
        private val NODE_DEFINITION = ProjectDefinition(
            kind = ProjectKind.Node,
            slug = "linkora-node-sample",
            displayName = "Linkora Node Sample",
            assetRoot = "starter-node",
            files = listOf(
                "package.json",
                "server.js",
                "public/index.html",
                "public/styles.css",
                "public/app.js",
                "public/linkora-mark.svg",
            ),
        )
        private val PHP_DEFINITION = ProjectDefinition(
            kind = ProjectKind.Php,
            slug = "linkora-php-sample",
            displayName = "Linkora PHP Sample",
            assetRoot = "starter-php",
            files = listOf("index.php", "styles.css"),
        )
        private val NODE_ENTRY_CANDIDATES = listOf(
            "server.js",
            "server.mjs",
            "server.cjs",
            "index.js",
            "index.mjs",
            "index.cjs",
            "app.js",
            "app.mjs",
            "app.cjs",
        )
        private val NODE_START_PATTERN = Regex("^\\s*node\\s+([A-Za-z0-9_./-]+)\\s*$")
        private val IGNORED_NODE_DIRECTORIES = setOf("node_modules", ".git", ".linkora")
        private val SQLITE_COMPATIBILITY_DRIVERS = listOf("better-sqlite3", "sqlite3")
        private const val NODE_RUNTIME_PROJECT_ROOT = "node/projects"
        private const val PHP_RUNTIME_PROJECT_ROOT = "php/projects"
        private const val SQLITE_PROJECT_ROOT = "sqlite/projects"
        private const val PANEL_PROJECT_ROOT = "panel-projects"
        const val MAX_PANEL_FILE_BYTES = 128 * 1024
        private const val MAX_PANEL_PROJECT_BYTES = 1024L * 1024L * 1024L
        private const val MAX_PANEL_PROJECT_ENTRIES = 20_000
        private const val PHP_ENTRY_POINT = "index.php"
        private const val PHP_SERVER_COMMAND = "php -S {HOST}:{PORT} -t ."
        private const val PHP_ARTISAN_COMMAND =
            "php artisan serve --host={HOST} --port={PORT}"
        private const val LEGACY_NODE_RUNTIME_PROJECT_PATH = "$NODE_RUNTIME_PROJECT_ROOT/active"
        private const val LINKORA_RUNTIME_DIRECTORY = ".linkora"
        private const val IMPORTED_SOURCE_MANIFEST = "imported-source-files.txt"
        private const val PREFERENCES = "project_workspace"
        private const val ACTIVE_KIND_KEY = "active_project_kind"
        private const val LEGACY_SELECTED_TREE_KEY = "selected_tree_uri"
        private const val LEGACY_RUNTIME_MIGRATED_KEY = "legacy_node_runtime_migrated"
        private const val MAX_VISIBLE_FILES = 24
        private const val MAX_TREE_DEPTH = 32
        private val DOCUMENT_COLUMNS = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
        )
    }
}

private data class ProjectDefinition(
    val kind: ProjectKind,
    val slug: String,
    val displayName: String,
    val assetRoot: String,
    val files: List<String>,
) {
    val downloadPath: String
        get() = "Download/LinkoraProjects/$slug/"
}

private data class PanelProjectUsage(
    val entries: Int,
    val bytes: Long,
)

private data class NodeManifest(
    val main: String?,
    val startEntry: String?,
    val scripts: List<String>,
    val hasDependencies: Boolean,
    val sqliteCompatibilityDrivers: List<String>,
)

private data class NodeInspection(
    val entryPoint: String?,
    val commands: List<String>,
    val defaultCommand: String,
    val hasDependencies: Boolean,
    val sqliteCompatibilityDrivers: List<String>,
)

private data class DocumentEntry(
    val id: String,
    val name: String,
    val mimeType: String,
    val size: Long,
) {
    val isDirectory: Boolean
        get() = mimeType == DocumentsContract.Document.MIME_TYPE_DIR
}

class ProjectFile(
    val input: InputStream,
    val length: Long,
    val mimeType: String,
) : AutoCloseable {
    override fun close() = input.close()
}
