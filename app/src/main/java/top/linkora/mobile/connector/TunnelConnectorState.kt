package top.linkora.mobile.connector

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

sealed interface TunnelConnectorState {
    data object Stopped : TunnelConnectorState
    data class Starting(val hostname: String) : TunnelConnectorState
    data class Running(val hostname: String) : TunnelConnectorState
    data class Reconnecting(val hostname: String, val attempt: Int) : TunnelConnectorState
    data class Error(val hostname: String, val message: String) : TunnelConnectorState
}

object TunnelConnectorStatus {
    private const val MAX_LOG_LINES = 100
    private val _state = MutableStateFlow<TunnelConnectorState>(TunnelConnectorState.Stopped)
    private val _logs = MutableStateFlow<List<String>>(emptyList())
    private val _startedAtElapsedMs = MutableStateFlow<Long?>(null)

    val state = _state.asStateFlow()
    val logs = _logs.asStateFlow()

    fun uptimeSeconds(): Long? {
        if (_state.value !is TunnelConnectorState.Running) return null
        val startedAt = _startedAtElapsedMs.value ?: return null
        return ((SystemClock.elapsedRealtime() - startedAt) / 1_000L).coerceAtLeast(0L)
    }

    internal fun update(state: TunnelConnectorState) {
        _state.value = state
        _startedAtElapsedMs.value = if (state is TunnelConnectorState.Running) {
            _startedAtElapsedMs.value ?: SystemClock.elapsedRealtime()
        } else {
            null
        }
    }

    internal fun appendLog(line: String, clear: Boolean = false) {
        if (clear) {
            _logs.value = emptyList()
            if (line.isBlank()) return
        }
        val clean = line.replace(Regex("[\\p{Cntrl}&&[^\\t]]"), "").take(500)
        if (clean.isBlank()) return
        _logs.update { (it + clean).takeLast(MAX_LOG_LINES) }
    }
}
