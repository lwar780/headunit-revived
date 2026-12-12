package com.andrerinas.openheadunit.theme

import android.content.Context
import com.andrerinas.openheadunit.utils.Settings

/**
 * Process-wide access to the persisted theme choices.
 *
 * Settings is cheap to construct and reads the same default SharedPreferences file, so one
 * lazily created instance is shared by every caller. Only the application context is retained,
 * never an Activity. Callers pass any context; the first call wins.
 */
object ThemeAccess {

    @Volatile
    private var instance: ThemeStore? = null

    fun store(context: Context): ThemeStore {
        val existing = instance
        if (existing != null) return existing
        return synchronized(this) {
            instance ?: SettingsThemeStore(Settings(context.applicationContext)).also { instance = it }
        }
    }
}
