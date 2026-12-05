package top.linkora.mobile.ui

import android.content.Context

private const val PREFERENCES_NAME = "installed_extension_shelf"
private const val VISIBLE_PACKAGES_KEY = "visible_packages"

object InstalledExtensionShelfPreferences {
    fun load(context: Context): Set<String>? = context
        .getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
        .getStringSet(VISIBLE_PACKAGES_KEY, null)
        ?.toSet()

    fun save(context: Context, packageNames: Set<String>) {
        context
            .getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
            .edit()
            .putStringSet(VISIBLE_PACKAGES_KEY, packageNames)
            .apply()
    }
}
