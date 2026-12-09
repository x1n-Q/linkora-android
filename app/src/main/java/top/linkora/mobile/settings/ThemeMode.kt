package top.linkora.mobile.settings

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ThemeMode(val id: String, val label: String) {
    System("system", "System"),
    Light("light", "Light"),
    Dark("dark", "Dark"),
    ;

    fun resolveDark(isSystemDark: Boolean): Boolean = when (this) {
        System -> isSystemDark
        Light -> false
        Dark -> true
    }

    companion object {
        fun fromId(raw: String?): ThemeMode = entries.firstOrNull { it.id == raw } ?: System
    }
}

class ThemeModeSettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun read(): ThemeMode = ThemeMode.fromId(prefs.getString(KEY_THEME_MODE, ThemeMode.System.id))

    fun save(mode: ThemeMode) {
        prefs.edit().putString(KEY_THEME_MODE, mode.id).apply()
    }

    fun isDarkNow(context: Context): Boolean {
        val systemDark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        return read().resolveDark(systemDark)
    }

    private companion object {
        const val PREFS_NAME = "linkora_theme_settings"
        const val KEY_THEME_MODE = "theme_mode"
    }
}

class ThemeModeViewModel(application: Application) : AndroidViewModel(application) {
    private val settings = ThemeModeSettings(application)
    private val _mode = MutableStateFlow(settings.read())

    val mode = _mode.asStateFlow()

    fun select(mode: ThemeMode) {
        settings.save(mode)
        _mode.value = mode
    }
}
