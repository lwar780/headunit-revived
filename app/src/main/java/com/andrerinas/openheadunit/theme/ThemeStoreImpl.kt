package com.andrerinas.openheadunit.theme

import com.andrerinas.openheadunit.utils.Settings

/**
 * [ThemeStore] backed by [Settings] so every themed surface reads the same persisted values.
 *
 * minSdk 16: listeners live in a plain [MutableList] guarded by `synchronized` on the list
 * itself (no ConcurrentLinkedDeque, no CopyOnWriteArrayList). Every setter fires the listeners
 * synchronously on the calling thread; listeners must stay cheap. [ThemeBus] funnels those
 * changes to the UI.
 */
class SettingsThemeStore(private val settings: Settings) : ThemeStore {

    private val listeners = mutableListOf<() -> Unit>()

    override fun themeId(): ThemeId = settings.themeId

    override fun setThemeId(id: ThemeId) {
        settings.themeId = id
        notifyChanged()
    }

    override fun accentHueShift(): Int = settings.accentHueShift

    override fun setAccentHueShift(degrees: Int) {
        settings.accentHueShift = degrees
        notifyChanged()
    }

    override fun autoSwitch(): Boolean = settings.autoSwitch

    override fun setAutoSwitch(enabled: Boolean) {
        settings.autoSwitch = enabled
        notifyChanged()
    }

    override fun liveAmbient(): Boolean = settings.liveAmbient

    override fun setLiveAmbient(enabled: Boolean) {
        settings.liveAmbient = enabled
        notifyChanged()
    }

    override fun driveAutoTheme(): Boolean = settings.driveAutoTheme

    override fun setDriveAutoTheme(enabled: Boolean) {
        settings.driveAutoTheme = enabled
        notifyChanged()
    }

    override fun addListener(listener: () -> Unit) {
        synchronized(listeners) { listeners.add(listener) }
    }

    override fun removeListener(listener: () -> Unit) {
        synchronized(listeners) { listeners.remove(listener) }
    }

    /** Fires every registered listener synchronously, in registration order. */
    private fun notifyChanged() {
        val snapshot = synchronized(listeners) { listeners.toList() }
        for (listener in snapshot) {
            listener()
        }
    }
}
