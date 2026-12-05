package top.linkora.mobile.settings

import android.content.Context

enum class AppMode(val id: String) {
    LinkoraManaged("linkora_managed"),
    Standalone("standalone"),
}

class AppModeSettings(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )

    fun read(): AppMode? {
        val stored = preferences.getString(KEY_MODE, null) ?: return null
        return AppMode.entries.firstOrNull { it.id == stored }
    }

    fun save(mode: AppMode) {
        preferences.edit().putString(KEY_MODE, mode.id).apply()
    }

    private companion object {
        const val PREFERENCES_NAME = "linkora_app_settings"
        const val KEY_MODE = "service_mode"
    }
}
