package top.linkora.mobile.settings

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class AppModeViewModel(application: Application) : AndroidViewModel(application) {
    private val settings = AppModeSettings(application)
    private val _mode = MutableStateFlow(settings.read())

    val mode = _mode.asStateFlow()

    fun select(mode: AppMode) {
        settings.save(mode)
        _mode.value = mode
    }
}
