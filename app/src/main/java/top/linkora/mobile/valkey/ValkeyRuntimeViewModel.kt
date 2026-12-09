package top.linkora.mobile.valkey

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ValkeyRuntimeViewModel(application: Application) : AndroidViewModel(application) {
    val state: StateFlow<ValkeyRuntimeState> = ValkeyRuntimeStatus.state

    init {
        ValkeyRuntimeStatus.setCredentials(ValkeyCredentialStore.load(application))
    }

    fun start() = ValkeyRuntimeService.start(getApplication())

    fun restart() = ValkeyRuntimeService.restart(getApplication())

    fun stop() = ValkeyRuntimeService.stop(getApplication())
}

enum class ValkeyExplorerMode {
    Keys,
    Command,
}

data class ValkeyExplorerState(
    val mode: ValkeyExplorerMode = ValkeyExplorerMode.Keys,
    val stats: ValkeyServerStats? = null,
    val keys: List<ValkeyKeyEntry> = emptyList(),
    val selectedKey: ValkeyKeyDetail? = null,
    val commandInput: String = "PING",
    val commandOutput: String? = null,
    val lastElapsedMs: Long? = null,
    val isLoading: Boolean = false,
    val error: String? = null,
    val message: String? = null,
)

class ValkeyExplorerViewModel(application: Application) : AndroidViewModel(application) {
    private val _state = MutableStateFlow(ValkeyExplorerState())
    val state: StateFlow<ValkeyExplorerState> = _state.asStateFlow()

    fun setMode(mode: ValkeyExplorerMode) {
        _state.update { it.copy(mode = mode, error = null) }
    }

    fun updateCommand(value: String) {
        _state.update { it.copy(commandInput = value) }
    }

    fun clearSelection() {
        _state.update { it.copy(selectedKey = null, error = null) }
    }

    fun refresh(pattern: String = "*") {
        val creds = ValkeyCredentialStore.load(getApplication())
        _state.update { it.copy(isLoading = true, error = null) }
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    val stats = ValkeyClient.stats(creds)
                    val keys = ValkeyClient.scanKeys(creds, pattern, limit = 100)
                    stats to keys
                }
            }
            outcome.onSuccess { (stats, keys) ->
                _state.update {
                    it.copy(
                        stats = stats,
                        keys = keys,
                        isLoading = false,
                        error = null,
                    )
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        isLoading = false,
                        error = err.message ?: "Valkey is not running.",
                    )
                }
            }
        }
    }

    fun inspectKey(key: String) {
        val creds = ValkeyCredentialStore.load(getApplication())
        _state.update { it.copy(isLoading = true, error = null) }
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching { ValkeyClient.inspectKey(creds, key) }
            }
            outcome.onSuccess { detail ->
                _state.update { it.copy(selectedKey = detail, isLoading = false, error = null) }
            }.onFailure { err ->
                _state.update { it.copy(isLoading = false, error = err.message ?: "Could not inspect key.") }
            }
        }
    }

    fun setKey(key: String, value: String, ttlSeconds: Long?) {
        val creds = ValkeyCredentialStore.load(getApplication())
        _state.update { it.copy(isLoading = true, error = null, message = null) }
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    ValkeyClient.setString(creds, key, value, ttlSeconds)
                    val stats = ValkeyClient.stats(creds)
                    val keys = ValkeyClient.scanKeys(creds, "*", limit = 100)
                    stats to keys
                }
            }
            outcome.onSuccess { (stats, keys) ->
                _state.update {
                    it.copy(
                        stats = stats,
                        keys = keys,
                        isLoading = false,
                        error = null,
                        message = "Saved key \"${key.trim()}\".",
                    )
                }
            }.onFailure { err ->
                _state.update { it.copy(isLoading = false, error = err.message ?: "Could not save key.") }
            }
        }
    }

    fun deleteKey(key: String) {
        val creds = ValkeyCredentialStore.load(getApplication())
        _state.update { it.copy(isLoading = true, error = null, message = null) }
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    ValkeyClient.deleteKey(creds, key)
                    val stats = ValkeyClient.stats(creds)
                    val keys = ValkeyClient.scanKeys(creds, "*", limit = 100)
                    stats to keys
                }
            }
            outcome.onSuccess { (stats, keys) ->
                _state.update {
                    it.copy(
                        stats = stats,
                        keys = keys,
                        selectedKey = null,
                        isLoading = false,
                        error = null,
                        message = "Deleted key \"$key\".",
                    )
                }
            }.onFailure { err ->
                _state.update { it.copy(isLoading = false, error = err.message ?: "Could not delete key.") }
            }
        }
    }

    fun runCommand(overrideCommand: String? = null) {
        val cmd = (overrideCommand ?: _state.value.commandInput).trim()
        if (overrideCommand != null) _state.update { it.copy(commandInput = overrideCommand) }
        val creds = ValkeyCredentialStore.load(getApplication())
        _state.update { it.copy(isLoading = true, error = null, message = null) }
        viewModelScope.launch {
            val started = System.currentTimeMillis()
            val outcome = withContext(Dispatchers.IO) {
                runCatching { ValkeyClient.executeCommand(creds, cmd) }
            }
            val elapsed = (System.currentTimeMillis() - started).coerceAtLeast(0L)
            outcome.onSuccess { output ->
                _state.update {
                    it.copy(
                        commandOutput = output,
                        lastElapsedMs = elapsed,
                        isLoading = false,
                        error = null,
                    )
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        lastElapsedMs = elapsed,
                        isLoading = false,
                        error = err.message ?: "Command failed.",
                    )
                }
            }
        }
    }
}
