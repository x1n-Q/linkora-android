package top.linkora.module.contract

data class ShelfTileContribution(
    val label: String,
    val icon: String? = null,
    val action: String = "openMain",
) {
    init {
        require(label.isNotBlank() && label.length <= 40) { "Invalid shelfTile label." }
        require(action.isNotBlank() && action.length <= 64) { "Invalid shelfTile action." }
    }
}

data class ProjectActionContribution(
    val id: String,
    val label: String,
    val whenExpr: String? = null,
) {
    init {
        require(id.isNotBlank() && id.length <= 64) { "Invalid projectAction id." }
        require(label.isNotBlank() && label.length <= 64) { "Invalid projectAction label." }
    }
}

data class StatusCardContribution(
    val title: String,
    val refreshOn: List<String> = emptyList(),
) {
    init {
        require(title.isNotBlank() && title.length <= 60) { "Invalid statusCard title." }
    }
}

data class SettingsPageContribution(
    val openAction: String,
) {
    init {
        require(openAction.isNotBlank() && openAction.length <= 128) { "Invalid settingsPage openAction." }
    }
}

data class ExtensionContributions(
    val shelfTile: ShelfTileContribution? = null,
    val projectActions: List<ProjectActionContribution> = emptyList(),
    val statusCard: StatusCardContribution? = null,
    val settingsPage: SettingsPageContribution? = null,
)

/**
 * Declarative extension descriptor shipped at `assets/linkora-extension.json`
 * and returned from `ILinkoraGenericExtension.descriptor()`. Unknown JSON fields
 * are ignored for forward compatibility.
 */
data class ExtensionDescriptor(
    val schema: String = LinkoraModularContract.EXTENSION_SCHEMA_V1,
    val id: String,
    val name: String,
    val version: String,
    val requires: List<String> = emptyList(),
    val optional: List<String> = emptyList(),
    val contributes: ExtensionContributions = ExtensionContributions(),
    val events: List<String> = emptyList(),
    val summary: String? = null,
) {
    init {
        require(schema == LinkoraModularContract.EXTENSION_SCHEMA_V1) {
            "Unsupported extension descriptor schema: '$schema'."
        }
        require(ID_PATTERN.matches(id)) { "Invalid extension id: '$id'." }
        require(name.isNotBlank() && name.length <= 80) { "Invalid extension name." }
        require(VERSION_PATTERN.matches(version)) { "Invalid extension version: '$version'." }
        require(requires.all(CAP_PATTERN::matches)) { "Invalid required capability name." }
        require(optional.all(CAP_PATTERN::matches)) { "Invalid optional capability name." }
        require(contributes.projectActions.size <= MAX_PROJECT_ACTIONS) {
            "Too many project actions (max $MAX_PROJECT_ACTIONS)."
        }
    }

    fun allDeclaredCapabilities(): Set<String> = (requires + optional).toSet()

    fun toJson(): String {
        val root = linkedMapOf<String, Any?>(
            "schema" to schema,
            "id" to id,
            "name" to name,
            "version" to version,
            "requires" to requires,
            "optional" to optional,
        )
        if (summary != null) root["summary"] = summary
        val contrib = linkedMapOf<String, Any?>()
        contributes.shelfTile?.let { tile ->
            val m = linkedMapOf<String, Any?>("label" to tile.label, "action" to tile.action)
            if (tile.icon != null) m["icon"] = tile.icon
            contrib["shelfTile"] = m
        }
        if (contributes.projectActions.isNotEmpty()) {
            contrib["projectActions"] = contributes.projectActions.map { act ->
                val m = linkedMapOf<String, Any?>("id" to act.id, "label" to act.label)
                if (act.whenExpr != null) m["when"] = act.whenExpr
                m
            }
        }
        contributes.statusCard?.let { card ->
            contrib["statusCard"] = linkedMapOf<String, Any?>(
                "title" to card.title,
                "refreshOn" to card.refreshOn,
            )
        }
        contributes.settingsPage?.let { page ->
            contrib["settingsPage"] = linkedMapOf<String, Any?>("openAction" to page.openAction)
        }
        if (contrib.isNotEmpty()) root["contributes"] = contrib
        if (events.isNotEmpty()) root["events"] = events
        return ContractJson.stringify(root)
    }

    companion object {
        const val MAX_PROJECT_ACTIONS = 12
        private val ID_PATTERN = Regex("[a-z][a-z0-9]*(?:[.-][a-z0-9]+)+")
        private val VERSION_PATTERN = Regex("[A-Za-z0-9][A-Za-z0-9._+-]{0,63}")
        private val CAP_PATTERN = Regex("[a-z][a-z0-9]*(?:[.-][a-z0-9]+)+")

        fun fromJson(raw: String): ExtensionDescriptor {
            val obj = ContractJson.parseObject(raw)
            return try {
                val contribObj = obj.optObject("contributes")
                val contributes = if (contribObj != null) {
                    val shelfTile = contribObj.optObject("shelfTile")?.let {
                        ShelfTileContribution(
                            label = it.reqString("label"),
                            icon = it.optString("icon"),
                            action = it.optString("action") ?: "openMain",
                        )
                    }
                    val projectActions = contribObj.optList("projectActions").map { rawAct ->
                        @Suppress("UNCHECKED_CAST")
                        val item = rawAct as? Map<String, Any?>
                            ?: throw LinkoraModuleFormatException("Each projectAction must be a JSON object.")
                        ProjectActionContribution(
                            id = item.reqString("id"),
                            label = item.reqString("label"),
                            whenExpr = item.optString("when"),
                        )
                    }
                    val statusCard = contribObj.optObject("statusCard")?.let {
                        StatusCardContribution(
                            title = it.reqString("title"),
                            refreshOn = it.optStringList("refreshOn"),
                        )
                    }
                    val settingsPage = contribObj.optObject("settingsPage")?.let {
                        SettingsPageContribution(openAction = it.reqString("openAction"))
                    }
                    ExtensionContributions(
                        shelfTile = shelfTile,
                        projectActions = projectActions,
                        statusCard = statusCard,
                        settingsPage = settingsPage,
                    )
                } else {
                    ExtensionContributions()
                }
                ExtensionDescriptor(
                    schema = obj.reqString("schema"),
                    id = obj.reqString("id"),
                    name = obj.reqString("name"),
                    version = obj.reqString("version"),
                    requires = obj.optStringList("requires"),
                    optional = obj.optStringList("optional"),
                    contributes = contributes,
                    events = obj.optStringList("events"),
                    summary = obj.optString("summary"),
                )
            } catch (err: IllegalArgumentException) {
                throw LinkoraModuleFormatException(err.message ?: "Invalid extension descriptor.")
            }
        }
    }
}
