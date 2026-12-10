package top.linkora.module.contract

enum class RuntimeKind(val wireValue: String, val label: String) {
    AppServer("app-server", "App server"),
    Database("database", "Database"),
    Worker("worker", "Worker"),
    StaticTool("static-tool", "Static tool");

    companion object {
        fun fromWire(value: String): RuntimeKind =
            entries.firstOrNull { it.wireValue == value }
                ?: throw LinkoraModuleFormatException("Unsupported runtime kind: '$value'.")
    }
}

enum class RuntimeHealthCheckType(val wireValue: String) {
    Http("http"),
    Tcp("tcp"),
    None("none");

    companion object {
        fun fromWire(value: String): RuntimeHealthCheckType =
            entries.firstOrNull { it.wireValue == value }
                ?: throw LinkoraModuleFormatException("Unsupported healthCheck type: '$value'.")
    }
}

enum class RuntimeSettingType(val wireValue: String) {
    StringType("string"),
    IntType("int"),
    BoolType("bool"),
    Choice("choice"),
    Env("env"),
    File("file"),
    Secret("secret");

    companion object {
        fun fromWire(value: String): RuntimeSettingType =
            entries.firstOrNull { it.wireValue == value }
                ?: throw LinkoraModuleFormatException("Unsupported setting type: '$value'.")
    }
}

data class RuntimeDetectRule(
    val anyFile: List<String> = emptyList(),
    val allFiles: List<String> = emptyList(),
    val extensions: List<String> = emptyList(),
    val priority: Int = 50,
) {
    fun matches(fileNames: Set<String>): Boolean {
        if (anyFile.isEmpty() && allFiles.isEmpty() && extensions.isEmpty()) return false
        val normalized = fileNames.map { it.lowercase() }.toSet()
        if (allFiles.isNotEmpty() && !allFiles.all { it.lowercase() in normalized }) return false
        val anyOk = anyFile.isEmpty() || anyFile.any { it.lowercase() in normalized }
        val extOk = extensions.isEmpty() || extensions.any { ext ->
            val clean = if (ext.startsWith(".")) ext.lowercase() else ".${ext.lowercase()}"
            normalized.any { it.endsWith(clean) }
        }
        return if (anyFile.isNotEmpty() && extensions.isNotEmpty()) {
            anyOk || extOk
        } else {
            anyOk && extOk
        }
    }
}

data class RuntimeHealthCheck(
    val type: RuntimeHealthCheckType = RuntimeHealthCheckType.None,
    val path: String = "/",
    val timeoutMs: Int = 15_000,
) {
    init {
        require(timeoutMs in 500..120_000) { "healthCheck.timeoutMs must be between 500 and 120000." }
    }
}

data class RuntimeSettingSpec(
    val key: String,
    val type: RuntimeSettingType,
    val label: String,
    val defaultValue: String? = null,
    val min: Int? = null,
    val max: Int? = null,
    val options: List<String> = emptyList(),
    val required: Boolean = false,
) {
    init {
        require(KEY_PATTERN.matches(key)) { "Invalid setting key: '$key'." }
        require(label.isNotBlank() && label.length <= 80) { "Invalid setting label for '$key'." }
        if (type == RuntimeSettingType.Choice) {
            require(options.isNotEmpty()) { "Choice setting '$key' must declare at least one option." }
        }
        if (min != null && max != null) {
            require(min <= max) { "Setting '$key' min ($min) exceeds max ($max)." }
        }
    }

    companion object {
        private val KEY_PATTERN = Regex("[a-zA-Z][a-zA-Z0-9_.-]{0,63}")
    }
}

data class RuntimeActionSpec(
    val id: String,
    val label: String,
    val longRunning: Boolean = false,
) {
    init {
        require(ID_PATTERN.matches(id)) { "Invalid action id: '$id'." }
        require(label.isNotBlank() && label.length <= 64) { "Invalid action label for '$id'." }
    }

    companion object {
        private val ID_PATTERN = Regex("[a-zA-Z][a-zA-Z0-9_.-]{0,63}")
    }
}

data class RuntimeTemplateSpec(
    val id: String,
    val label: String,
    val asset: String,
) {
    init {
        require(id.isNotBlank() && id.length <= 64) { "Invalid template id." }
        require(label.isNotBlank() && label.length <= 80) { "Invalid template label." }
        require(asset.isNotBlank() && !asset.startsWith("/") && !asset.contains("..")) {
            "Invalid template asset path: '$asset'."
        }
    }
}

/**
 * Declarative runtime descriptor shipped at `assets/linkora-runtime.json` and
 * returned from `describe` / `descriptor()`. Unknown JSON fields are ignored for
 * forward compatibility.
 */
data class RuntimeDescriptor(
    val schema: String = LinkoraModularContract.RUNTIME_SCHEMA_V1,
    val id: String,
    val name: String,
    val version: String,
    val kind: RuntimeKind,
    val abis: List<String> = listOf("arm64-v8a"),
    val detect: RuntimeDetectRule? = null,
    val defaultEntry: String? = null,
    val needsPort: Boolean = false,
    val defaultPort: Int? = null,
    val healthCheck: RuntimeHealthCheck? = null,
    val settings: List<RuntimeSettingSpec> = emptyList(),
    val actions: List<RuntimeActionSpec> = emptyList(),
    val templates: List<RuntimeTemplateSpec> = emptyList(),
    val provides: List<String> = emptyList(),
    val openAction: String? = null,
    val summary: String? = null,
) {
    init {
        require(schema == LinkoraModularContract.RUNTIME_SCHEMA_V1) {
            "Unsupported runtime descriptor schema: '$schema'."
        }
        require(ID_PATTERN.matches(id)) { "Invalid runtime id: '$id'." }
        require(name.isNotBlank() && name.length <= 80) { "Invalid runtime name." }
        require(VERSION_PATTERN.matches(version)) { "Invalid runtime version: '$version'." }
        require(abis.isNotEmpty()) { "Runtime descriptor must list at least one ABI." }
        require(settings.size <= MAX_SETTINGS) { "Too many settings declared (max $MAX_SETTINGS)." }
        require(actions.size <= MAX_ACTIONS) { "Too many actions declared (max $MAX_ACTIONS)." }
        require(settings.map { it.key }.toSet().size == settings.size) {
            "Duplicate setting keys in runtime descriptor."
        }
        require(actions.map { it.id }.toSet().size == actions.size) {
            "Duplicate action IDs in runtime descriptor."
        }
        if (defaultPort != null) {
            require(defaultPort in 1024..65535) { "defaultPort must be between 1024 and 65535." }
        }
    }

    fun toJson(): String {
        val root = linkedMapOf<String, Any?>(
            "schema" to schema,
            "id" to id,
            "name" to name,
            "version" to version,
            "kind" to kind.wireValue,
            "abis" to abis,
            "needsPort" to needsPort,
        )
        if (summary != null) root["summary"] = summary
        if (defaultEntry != null) root["defaultEntry"] = defaultEntry
        if (defaultPort != null) root["defaultPort"] = defaultPort
        if (detect != null) {
            val d = linkedMapOf<String, Any?>("priority" to detect.priority)
            if (detect.anyFile.isNotEmpty()) d["anyFile"] = detect.anyFile
            if (detect.allFiles.isNotEmpty()) d["allFiles"] = detect.allFiles
            if (detect.extensions.isNotEmpty()) d["extensions"] = detect.extensions
            root["detect"] = d
        }
        if (healthCheck != null) {
            root["healthCheck"] = linkedMapOf<String, Any?>(
                "type" to healthCheck.type.wireValue,
                "path" to healthCheck.path,
                "timeoutMs" to healthCheck.timeoutMs,
            )
        }
        if (settings.isNotEmpty()) {
            root["settings"] = settings.map { s ->
                val m = linkedMapOf<String, Any?>(
                    "key" to s.key,
                    "type" to s.type.wireValue,
                    "label" to s.label,
                )
                if (s.defaultValue != null) {
                    m["default"] = when (s.type) {
                        RuntimeSettingType.IntType -> s.defaultValue.toIntOrNull() ?: s.defaultValue
                        RuntimeSettingType.BoolType -> s.defaultValue.equals("true", ignoreCase = true)
                        else -> s.defaultValue
                    }
                }
                if (s.min != null) m["min"] = s.min
                if (s.max != null) m["max"] = s.max
                if (s.options.isNotEmpty()) m["options"] = s.options
                if (s.required) m["required"] = true
                m
            }
        }
        if (actions.isNotEmpty()) {
            root["actions"] = actions.map { a ->
                linkedMapOf<String, Any?>(
                    "id" to a.id,
                    "label" to a.label,
                    "longRunning" to a.longRunning,
                )
            }
        }
        if (templates.isNotEmpty()) {
            root["templates"] = templates.map { t ->
                linkedMapOf<String, Any?>(
                    "id" to t.id,
                    "label" to t.label,
                    "asset" to t.asset,
                )
            }
        }
        if (provides.isNotEmpty()) root["provides"] = provides
        if (openAction != null) root["openAction"] = openAction
        return ContractJson.stringify(root)
    }

    companion object {
        const val MAX_SETTINGS = 32
        const val MAX_ACTIONS = 16
        private val ID_PATTERN = Regex("[a-z][a-z0-9]*(?:[.-][a-z0-9]+)+")
        private val VERSION_PATTERN = Regex("[A-Za-z0-9][A-Za-z0-9._+-]{0,63}")

        fun fromJson(raw: String): RuntimeDescriptor {
            val obj = ContractJson.parseObject(raw)
            return try {
                val detectObj = obj.optObject("detect")
                val detect = detectObj?.let {
                    RuntimeDetectRule(
                        anyFile = it.optStringList("anyFile"),
                        allFiles = it.optStringList("allFiles"),
                        extensions = it.optStringList("extensions"),
                        priority = it.optInt("priority") ?: 50,
                    )
                }
                val hcObj = obj.optObject("healthCheck")
                val healthCheck = hcObj?.let {
                    RuntimeHealthCheck(
                        type = RuntimeHealthCheckType.fromWire(it.reqString("type")),
                        path = it.optString("path") ?: "/",
                        timeoutMs = it.optInt("timeoutMs") ?: 15_000,
                    )
                }
                val settings = obj.optList("settings").map { rawItem ->
                    @Suppress("UNCHECKED_CAST")
                    val item = rawItem as? Map<String, Any?>
                        ?: throw LinkoraModuleFormatException("Each setting must be a JSON object.")
                    RuntimeSettingSpec(
                        key = item.reqString("key"),
                        type = RuntimeSettingType.fromWire(item.reqString("type")),
                        label = item.reqString("label"),
                        defaultValue = item["default"]?.toString(),
                        min = item.optInt("min"),
                        max = item.optInt("max"),
                        options = item.optStringList("options"),
                        required = item.optBoolean("required", false),
                    )
                }
                val actions = obj.optList("actions").map { rawItem ->
                    @Suppress("UNCHECKED_CAST")
                    val item = rawItem as? Map<String, Any?>
                        ?: throw LinkoraModuleFormatException("Each action must be a JSON object.")
                    RuntimeActionSpec(
                        id = item.reqString("id"),
                        label = item.reqString("label"),
                        longRunning = item.optBoolean("longRunning", false),
                    )
                }
                val templates = obj.optList("templates").map { rawItem ->
                    @Suppress("UNCHECKED_CAST")
                    val item = rawItem as? Map<String, Any?>
                        ?: throw LinkoraModuleFormatException("Each template must be a JSON object.")
                    RuntimeTemplateSpec(
                        id = item.reqString("id"),
                        label = item.reqString("label"),
                        asset = item.reqString("asset"),
                    )
                }
                RuntimeDescriptor(
                    schema = obj.reqString("schema"),
                    id = obj.reqString("id"),
                    name = obj.reqString("name"),
                    version = obj.reqString("version"),
                    kind = RuntimeKind.fromWire(obj.reqString("kind")),
                    abis = obj.optStringList("abis").ifEmpty { listOf("arm64-v8a") },
                    detect = detect,
                    defaultEntry = obj.optString("defaultEntry"),
                    needsPort = obj.optBoolean("needsPort", false),
                    defaultPort = obj.optInt("defaultPort"),
                    healthCheck = healthCheck,
                    settings = settings,
                    actions = actions,
                    templates = templates,
                    provides = obj.optStringList("provides"),
                    openAction = obj.optString("openAction"),
                    summary = obj.optString("summary"),
                )
            } catch (err: IllegalArgumentException) {
                throw LinkoraModuleFormatException(err.message ?: "Invalid runtime descriptor.")
            }
        }
    }
}
