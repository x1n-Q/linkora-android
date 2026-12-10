package top.linkora.mobile.nginx

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class NginxRuntimePhase {
    Idle,
    Preparing,
    Starting,
    Running,
    Stopping,
    Error,
}

data class NginxRuntimeState(
    val phase: NginxRuntimePhase = NginxRuntimePhase.Idle,
    val message: String = "Optional Nginx reverse proxy is ready to start.",
    val settings: NginxSettings = NginxSettings(),
    val uptimeSeconds: Long? = null,
    val memoryMb: Long? = null,
    val logs: List<String> = emptyList(),
) {
    val endpoint: String
        get() = settings.endpoint

    val isRunning: Boolean
        get() = phase == NginxRuntimePhase.Running

    val isBusy: Boolean
        get() = phase == NginxRuntimePhase.Preparing ||
            phase == NginxRuntimePhase.Starting ||
            phase == NginxRuntimePhase.Stopping
}

object NginxRuntimeStatus {
    private const val MAX_LOG_LINES = 300
    private val _state = MutableStateFlow(NginxRuntimeState())
    val state: StateFlow<NginxRuntimeState> = _state.asStateFlow()

    fun setSettings(settings: NginxSettings) {
        _state.update { it.copy(settings = settings) }
    }

    fun update(
        phase: NginxRuntimePhase,
        message: String,
        clearLogs: Boolean = false,
    ) {
        _state.update { current ->
            current.copy(
                phase = phase,
                message = message,
                uptimeSeconds = if (phase == NginxRuntimePhase.Running) current.uptimeSeconds ?: 0L else null,
                memoryMb = if (phase == NginxRuntimePhase.Running) current.memoryMb else null,
                logs = if (clearLogs) emptyList() else current.logs,
            )
        }
    }

    fun updateMetrics(uptimeSeconds: Long, memoryMb: Long) {
        _state.update { current ->
            if (current.phase != NginxRuntimePhase.Running) current
            else current.copy(uptimeSeconds = uptimeSeconds, memoryMb = memoryMb)
        }
    }

    fun appendLog(line: String) {
        val cleaned = line.trimEnd()
        if (cleaned.isEmpty()) return
        _state.update { current ->
            val next = (current.logs + cleaned).takeLast(MAX_LOG_LINES)
            current.copy(logs = next)
        }
    }
}
