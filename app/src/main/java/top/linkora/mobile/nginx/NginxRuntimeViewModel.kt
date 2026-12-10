package top.linkora.mobile.nginx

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
import java.io.File

data class NginxControlUiState(
    val settings: NginxSettings = NginxSettings(),
    val configText: String = "",
    val lastTestOk: Boolean? = null,
    val lastTestOutput: String? = null,
    val logs: List<String> = emptyList(),
    val isBusy: Boolean = false,
    val message: String? = null,
    val error: String? = null,
)

class NginxRuntimeViewModel(application: Application) : AndroidViewModel(application) {
    val runtimeState: StateFlow<NginxRuntimeState> = NginxRuntimeStatus.state
    private val _controlState = MutableStateFlow(NginxControlUiState())
    val controlState: StateFlow<NginxControlUiState> = _controlState.asStateFlow()

    init {
        val loaded = NginxConfigStore.loadSettings(application)
        NginxRuntimeStatus.setSettings(loaded)
        _controlState.update { it.copy(settings = loaded) }
    }

    fun start() = NginxRuntimeService.start(getApplication())

    fun restart() = NginxRuntimeService.restart(getApplication())

    fun stop() = NginxRuntimeService.stop(getApplication())

    fun refresh() {
        viewModelScope.launch {
            _controlState.update { it.copy(isBusy = true, error = null) }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val settings = NginxConfigStore.loadSettings(getApplication())
                    val text = NginxConfigStore.readConfigText(getApplication())
                    val logs = NginxRuntimeService.readRecentLogs(getApplication())
                    Triple(settings, text, logs)
                }
            }
            result.onSuccess { (settings, text, logs) ->
                NginxRuntimeStatus.setSettings(settings)
                _controlState.update {
                    it.copy(
                        settings = settings,
                        configText = text,
                        logs = logs,
                        isBusy = false,
                    )
                }
            }.onFailure { err ->
                _controlState.update { it.copy(isBusy = false, error = err.message) }
            }
        }
    }

    fun updateSettings(newSettings: NginxSettings, restartIfRunning: Boolean = true) {
        viewModelScope.launch {
            _controlState.update { it.copy(isBusy = true, error = null, message = null) }
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    val saved = NginxConfigStore.saveSettings(getApplication(), newSettings.copy(useCustomConfig = false))
                    val generated = NginxConfigStore.resetToGeneratedConfig(getApplication())
                    val test = NginxRuntimeService.runConfigTest(getApplication())
                    Triple(saved, generated, test)
                }
            }
            outcome.onSuccess { (saved, generated, test) ->
                NginxRuntimeStatus.setSettings(saved)
                _controlState.update {
                    it.copy(
                        settings = saved,
                        configText = generated,
                        lastTestOk = test.ok,
                        lastTestOutput = test.output,
                        isBusy = false,
                        message = if (test.ok) "Saved Nginx config (${saved.mode.label})." else null,
                        error = if (!test.ok) test.output else null,
                    )
                }
                if (test.ok && restartIfRunning && runtimeState.value.isRunning) {
                    NginxRuntimeService.restart(getApplication())
                }
            }.onFailure { err ->
                _controlState.update { it.copy(isBusy = false, error = err.message ?: "Failed to update Nginx settings.") }
            }
        }
    }

    fun updateConfigDraft(text: String) {
        _controlState.update { it.copy(configText = text) }
    }

    fun testConfig() {
        val draft = _controlState.value.configText
        viewModelScope.launch {
            _controlState.update { it.copy(isBusy = true, error = null, message = null) }
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    val temp = File(NginxConfigStore.tempDir(getApplication()), "test-nginx.conf")
                    NginxConfigStore.ensureLayout(getApplication())
                    temp.writeText(draft.ifBlank { NginxConfigStore.readConfigText(getApplication()) })
                    try {
                        NginxRuntimeService.runConfigTest(getApplication(), temp)
                    } finally {
                        temp.delete()
                    }
                }
            }
            outcome.onSuccess { test ->
                _controlState.update {
                    it.copy(
                        lastTestOk = test.ok,
                        lastTestOutput = test.output,
                        isBusy = false,
                        message = if (test.ok) "nginx -t: configuration is valid." else null,
                        error = if (!test.ok) test.output else null,
                    )
                }
            }.onFailure { err ->
                _controlState.update { it.copy(isBusy = false, error = err.message ?: "nginx -t failed.") }
            }
        }
    }

    fun saveCustomConfig(restartIfRunning: Boolean = true) {
        val draft = _controlState.value.configText
        viewModelScope.launch {
            _controlState.update { it.copy(isBusy = true, error = null, message = null) }
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    NginxConfigStore.ensureLayout(getApplication())
                    val temp = File(NginxConfigStore.tempDir(getApplication()), "candidate-nginx.conf")
                    temp.writeText(draft)
                    val test = try {
                        NginxRuntimeService.runConfigTest(getApplication(), temp)
                    } finally {
                        temp.delete()
                    }
                    if (test.ok) {
                        NginxConfigStore.writeCustomConfig(getApplication(), draft)
                    }
                    test to NginxConfigStore.loadSettings(getApplication())
                }
            }
            outcome.onSuccess { (test, settings) ->
                NginxRuntimeStatus.setSettings(settings)
                _controlState.update {
                    it.copy(
                        settings = settings,
                        lastTestOk = test.ok,
                        lastTestOutput = test.output,
                        isBusy = false,
                        message = if (test.ok) "Validated and saved custom nginx.conf." else null,
                        error = if (!test.ok) "Rejected invalid nginx.conf:\n${test.output}" else null,
                    )
                }
                if (test.ok && restartIfRunning && runtimeState.value.isRunning) {
                    NginxRuntimeService.restart(getApplication())
                }
            }.onFailure { err ->
                _controlState.update { it.copy(isBusy = false, error = err.message ?: "Could not save nginx.conf.") }
            }
        }
    }

    fun resetDefaultConfig() {
        viewModelScope.launch {
            _controlState.update { it.copy(isBusy = true, error = null, message = null) }
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    val text = NginxConfigStore.resetToGeneratedConfig(getApplication())
                    val settings = NginxConfigStore.loadSettings(getApplication())
                    text to settings
                }
            }
            outcome.onSuccess { (text, settings) ->
                NginxRuntimeStatus.setSettings(settings)
                _controlState.update {
                    it.copy(
                        settings = settings,
                        configText = text,
                        isBusy = false,
                        message = "Reset nginx.conf to Linkora default.",
                    )
                }
                if (runtimeState.value.isRunning) NginxRuntimeService.restart(getApplication())
            }.onFailure { err ->
                _controlState.update { it.copy(isBusy = false, error = err.message) }
            }
        }
    }
}
