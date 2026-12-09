package top.linkora.mobile.valkey

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class ValkeyRuntimePhase {
    Idle,
    Preparing,
    Starting,
    Running,
    Stopping,
    Error,
}

data class ValkeyRuntimeState(
    val phase: ValkeyRuntimePhase = ValkeyRuntimePhase.Idle,
    val message: String = "Optional key-value server is ready to start.",
    val credentials: ValkeyCredentials? = null,
    val uptimeSeconds: Long? = null,
    val memoryMb: Long? = null,
    val logs: List<String> = emptyList(),
) {
    val endpoint: String
        get() = credentials?.endpoint ?: "${ValkeyCredentialStore.HOST}:${ValkeyCredentialStore.PORT}"

    val isRunning: Boolean
        get() = phase == ValkeyRuntimePhase.Running

    val isBusy: Boolean
        get() = phase == ValkeyRuntimePhase.Preparing ||
            phase == ValkeyRuntimePhase.Starting ||
            phase == ValkeyRuntimePhase.Stopping
}

object ValkeyRuntimeStatus {
    private const val MAX_LOG_LINES = 300
    private val _state = MutableStateFlow(ValkeyRuntimeState())
    val state: StateFlow<ValkeyRuntimeState> = _state.asStateFlow()

    fun setCredentials(credentials: ValkeyCredentials) {
        _state.update { it.copy(credentials = credentials) }
    }

    fun update(
        phase: ValkeyRuntimePhase,
        message: String,
        clearLogs: Boolean = false,
    ) {
        _state.update { current ->
            current.copy(
                phase = phase,
                message = message,
                uptimeSeconds = if (phase == ValkeyRuntimePhase.Running) current.uptimeSeconds ?: 0L else null,
                memoryMb = if (phase == ValkeyRuntimePhase.Running) current.memoryMb else null,
                logs = if (clearLogs) emptyList() else current.logs,
            )
        }
    }

    fun updateMetrics(uptimeSeconds: Long, memoryMb: Long) {
        _state.update { current ->
            if (current.phase != ValkeyRuntimePhase.Running) current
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
