package com.andrerinas.openheadunit.theme

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ThemeBusTest {

    /**
     * In-memory [ThemeStore] mirroring [SettingsThemeStore]: listeners are guarded by
     * `synchronized` on a plain list and every setter fires a snapshot synchronously.
     */
    private class FakeThemeStore : ThemeStore {
        private var storedThemeId: ThemeId = ThemeId.STOCK
        private var storedHueShift: Int = 0
        private var storedAutoSwitch: Boolean = true
        private var storedLiveAmbient: Boolean = true
        private var driveAuto: Boolean = true
        private val listeners = mutableListOf<() -> Unit>()

        override fun themeId(): ThemeId = storedThemeId

        override fun setThemeId(id: ThemeId) {
            storedThemeId = id
            fire()
        }

        override fun accentHueShift(): Int = storedHueShift

        override fun setAccentHueShift(degrees: Int) {
            storedHueShift = degrees
            fire()
        }

        override fun autoSwitch(): Boolean = storedAutoSwitch

        override fun setAutoSwitch(enabled: Boolean) {
            storedAutoSwitch = enabled
            fire()
        }

        override fun liveAmbient(): Boolean = storedLiveAmbient

        override fun setLiveAmbient(enabled: Boolean) {
            storedLiveAmbient = enabled
            fire()
        }

        // Drive-aware theming defaults on in tests; updateDriveMoving exercises the path.
        override fun driveAutoTheme(): Boolean = driveAuto

        override fun setDriveAutoTheme(enabled: Boolean) {
            driveAuto = enabled
            fire()
        }

        override fun addListener(listener: () -> Unit) {
            synchronized(listeners) { listeners.add(listener) }
        }

        override fun removeListener(listener: () -> Unit) {
            synchronized(listeners) { listeners.remove(listener) }
        }

        private fun fire() {
            val snapshot = synchronized(listeners) { listeners.toList() }
            for (listener in snapshot) {
                listener()
            }
        }
    }

    private lateinit var store: FakeThemeStore

    @Before
    fun setUp() {
        store = FakeThemeStore()
        ThemeBus.init(store)
        ThemeBus.updateNight(false)
    }

    @Test
    fun initAndDaySwitchUsesDayTokens() {
        store.setThemeId(ThemeId.ORGANIC)

        assertEquals(ThemeId.ORGANIC, ThemeBus.themeId())
        assertEquals(BuiltInThemes.byId(ThemeId.ORGANIC).day, ThemeBus.tokens())
    }

    @Test
    fun nightWithAutoSwitchUsesNightTokens() {
        store.setThemeId(ThemeId.PASTEL)
        store.setAutoSwitch(true)

        ThemeBus.updateNight(true)

        assertEquals(BuiltInThemes.byId(ThemeId.PASTEL).night, ThemeBus.tokens())
        assertNotEquals(BuiltInThemes.byId(ThemeId.PASTEL).day, ThemeBus.tokens())
    }

    @Test
    fun driveMovingForcesNightWhileAutoSwitchOn() {
        store.setThemeId(ThemeId.PASTEL)

        ThemeBus.updateDriveMoving(true)

        assertEquals(BuiltInThemes.byId(ThemeId.PASTEL).night, ThemeBus.tokens())

        // Leaves the hub parked so later tests in the shared singleton see day tokens.
        ThemeBus.updateDriveMoving(false)

        assertEquals(BuiltInThemes.byId(ThemeId.PASTEL).day, ThemeBus.tokens())
    }

    @Test
    fun autoSwitchOffStaysOnDayTokens() {
        store.setThemeId(ThemeId.SPORT)
        store.setAutoSwitch(false)

        ThemeBus.updateNight(true)

        assertEquals(BuiltInThemes.byId(ThemeId.SPORT).day, ThemeBus.tokens())

        ThemeBus.updateNight(false)

        assertEquals(BuiltInThemes.byId(ThemeId.SPORT).day, ThemeBus.tokens())
    }

    @Test
    fun autoSwitchOnAgainUsesNightTokens() {
        store.setThemeId(ThemeId.SPORT)
        store.setAutoSwitch(false)
        ThemeBus.updateNight(true)
        assertEquals(BuiltInThemes.byId(ThemeId.SPORT).day, ThemeBus.tokens())

        store.setAutoSwitch(true)
        assertEquals(BuiltInThemes.byId(ThemeId.SPORT).night, ThemeBus.tokens())
    }

    @Test
    fun accentHueShiftChangesAccentThroughThemeColorMath() {
        store.setThemeId(ThemeId.ORGANIC)
        ThemeBus.updateNight(false)
        val base = BuiltInThemes.byId(ThemeId.ORGANIC).day

        store.setAccentHueShift(30)

        val shifted = ThemeBus.tokens()
        assertEquals(ThemeColorMath.hueShift(base.accent, 30), shifted.accent)
        assertEquals(ThemeColorMath.hueShift(base.accentSoft, 30), shifted.accentSoft)
        assertEquals(ThemeColorMath.hueShift(base.glow, 30), shifted.glow)
        assertEquals(base.background, shifted.background)
        assertEquals(base.surface, shifted.surface)
        assertNotEquals(base.accent, shifted.accent)
    }

    @Test
    fun listenerNotifiedOnNightChange() {
        val seen = mutableListOf<ThemeTokens>()
        val listener: (ThemeTokens) -> Unit = { seen.add(it) }
        ThemeBus.addListener(listener)

        try {
            ThemeBus.updateNight(true)

            assertTrue("listener not notified on updateNight", seen.isNotEmpty())
            assertEquals(BuiltInThemes.byId(ThemeId.STOCK).night, seen[seen.size - 1])
        } finally {
            ThemeBus.removeListener(listener)
        }
    }

    @Test
    fun listenerNotifiedOnStoreChangeAndRemovable() {
        var notifications = 0
        val listener: (ThemeTokens) -> Unit = { notifications++ }
        ThemeBus.addListener(listener)

        try {
            store.setThemeId(ThemeId.PASTEL)
            assertTrue("listener not notified on store change", notifications >= 1)

            store.setAccentHueShift(45)
            assertTrue("listener not notified on accent change", notifications >= 2)

            val beforeRemoval = notifications
            ThemeBus.removeListener(listener)
            store.setThemeId(ThemeId.STOCK)
            assertEquals("listener fired after removal", beforeRemoval, notifications)
        } finally {
            ThemeBus.removeListener(listener)
        }
    }

    @Test
    fun liveAmbientChangeNotifiesListeners() {
        val seen = mutableListOf<ThemeTokens>()
        val listener: (ThemeTokens) -> Unit = { seen.add(it) }
        ThemeBus.addListener(listener)

        try {
            store.setLiveAmbient(false)

            assertTrue("listener not notified on liveAmbient change", seen.isNotEmpty())
        } finally {
            ThemeBus.removeListener(listener)
        }
    }
}
