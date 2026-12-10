package top.linkora.mobile.runtime

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.linkora.mobile.module.LinkoraModuleInspection
import top.linkora.mobile.module.LinkoraModuleRegistry

data class RuntimePackUiState(
    val node: RuntimePackInspection,
    val php: RuntimePackInspection,
    val mariaDb: RuntimePackInspection,
    val sqlite: RuntimePackInspection,
    val valkey: RuntimePackInspection = RuntimePackInspection(
        spec = RuntimePacks.Valkey,
        state = RuntimePackState.Checking,
        message = "Checking Valkey...",
    ),
    val nginx: RuntimePackInspection = RuntimePackInspection(
        spec = RuntimePacks.Nginx,
        state = RuntimePackState.Checking,
        message = "Checking Nginx...",
    ),
    val connector: RuntimePackInspection,
    val modules: List<LinkoraModuleInspection> = emptyList(),
)

class RuntimePackViewModel(application: Application) : AndroidViewModel(application) {
    private val _uiState = MutableStateFlow(
        RuntimePackUiState(
            node = RuntimePackInspection(
                spec = RuntimePacks.Node,
                state = RuntimePackState.Checking,
                message = "Checking the Node.js Runtime Pack...",
            ),
            php = RuntimePackInspection(
                spec = RuntimePacks.Php,
                state = RuntimePackState.Checking,
                message = "Checking the PHP Runtime Pack...",
            ),
            mariaDb = RuntimePackInspection(
                spec = RuntimePacks.MariaDb,
                state = RuntimePackState.Checking,
                message = "Checking the MariaDB Runtime Pack...",
            ),
            sqlite = RuntimePackInspection(
                spec = RuntimePacks.Sqlite,
                state = RuntimePackState.Checking,
                message = "Checking SQLite...",
            ),
            valkey = RuntimePackInspection(
                spec = RuntimePacks.Valkey,
                state = RuntimePackState.Checking,
                message = "Checking Valkey...",
            ),
            nginx = RuntimePackInspection(
                spec = RuntimePacks.Nginx,
                state = RuntimePackState.Checking,
                message = "Checking Nginx...",
            ),
            connector = RuntimePackInspection(
                spec = RuntimePacks.Connector,
                state = RuntimePackState.Checking,
                message = "Checking the Linkora Connector Pack...",
            ),
        ),
    )
    val uiState = _uiState.asStateFlow()
    private var refreshJob: Job? = null

    init {
        refresh()
    }

    fun refresh() {
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            _uiState.value = withContext(Dispatchers.IO) { readState() }
        }
    }

    private fun readState() = RuntimePackUiState(
        node = RuntimePacks.inspectNode(getApplication()),
        php = RuntimePacks.inspectPhp(getApplication()),
        mariaDb = RuntimePacks.inspectMariaDb(getApplication()),
        sqlite = RuntimePacks.inspectSqlite(getApplication()),
        valkey = RuntimePacks.inspectValkey(getApplication()),
        nginx = RuntimePacks.inspectNginx(getApplication()),
        connector = RuntimePacks.inspectConnector(getApplication()),
        modules = LinkoraModuleRegistry(getApplication()).discover(),
    )
}
