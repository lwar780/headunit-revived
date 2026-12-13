package com.andrerinas.openheadunit.plugin

import android.content.Context
import android.view.View
import com.andrerinas.openheadunit.main.settings.SettingItem

/**
 * A feature that `core` leaves out and `full` bundles, AOSP-module style.
 *
 * [core] must never reference a plugin type directly; it talks to [PluginRegistry] only.
 */
interface OverlayPlugin {
    /** Builds this plugin's button for the projection overlay, or null when it is off. */
    fun createOverlayButton(context: Context): View?

    /** Runtime permission request code this plugin uses, or -1. */
    fun permissionRequestCode(): Int = -1

    /** Called for every permission answer so the plugin can finish what it started. */
    fun onPermissionResult(context: Context, requestCode: Int, granted: Boolean) = Unit
}

/** A plugin that contributes rows to the device settings screen. */
interface SettingsPlugin {
    /** Rows for the settings list; call [reload] after a change so the screen refreshes. */
    fun entries(context: Context, reload: () -> Unit): List<SettingItem>
}

/**
 * Late binding with one class lookup at start-up.
 *
 * `core` ships no FullPlugins class, so [install] quietly installs nothing; `full` ships it and
 * every bundled plugin registers. No service loader, no reflection per frame, no cost when idle.
 */
object PluginLoader {
    private const val FULL_PLUGINS = "com.andrerinas.openheadunit.plugin.FullPlugins"

    fun install() {
        runCatching {
            Class.forName(FULL_PLUGINS).getMethod("install").invoke(null)
        }
    }
}

/** Registry the core reads; plugins register into it from the `full` source set. */
object PluginRegistry {
    private val overlays = ArrayList<OverlayPlugin>()
    private val settingsPlugins = ArrayList<SettingsPlugin>()

    fun installOverlay(plugin: OverlayPlugin) {
        overlays += plugin
    }

    fun installSettings(plugin: SettingsPlugin) {
        settingsPlugins += plugin
    }

    fun overlayButtons(context: Context): List<View> =
        overlays.mapNotNull { it.createOverlayButton(context) }

    fun settingsEntries(context: Context, reload: () -> Unit): List<SettingItem> =
        settingsPlugins.flatMap { it.entries(context, reload) }

    fun dispatchPermissionResult(context: Context, requestCode: Int, granted: Boolean) {
        overlays.forEach { it.onPermissionResult(context, requestCode, granted) }
    }
}
