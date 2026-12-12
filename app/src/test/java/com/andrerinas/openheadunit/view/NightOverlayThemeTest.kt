package com.andrerinas.openheadunit.view

import android.app.Application
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.aap.NightOverlayOptions
import com.andrerinas.openheadunit.theme.ThemeBus
import com.andrerinas.openheadunit.theme.ThemeId
import com.andrerinas.openheadunit.theme.ThemeStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The night overlay's themed chrome: STOCK must keep the exact stock look, a theme must turn the
 * info rows into a top-centered pill in the theme tokens, and switching back must restore STOCK.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class NightOverlayThemeTest {

    /** In-memory store mirroring SettingsThemeStore; fires listeners synchronously. */
    private class FakeThemeStore : ThemeStore {
        private var id = ThemeId.STOCK
        private var hue = 0
        private var auto = false
        private var live = true
        private var driveAuto: Boolean = false
        private val listeners = mutableListOf<() -> Unit>()

        override fun themeId(): ThemeId = id

        override fun setThemeId(id: ThemeId) {
            this.id = id
            fire()
        }

        override fun accentHueShift(): Int = hue

        override fun setAccentHueShift(degrees: Int) {
            hue = degrees
            fire()
        }

        override fun autoSwitch(): Boolean = auto

        override fun setAutoSwitch(enabled: Boolean) {
            auto = enabled
            fire()
        }

        override fun liveAmbient(): Boolean = live

        override fun setLiveAmbient(enabled: Boolean) {
            live = enabled
            fire()
        }

        override fun driveAutoTheme(): Boolean = driveAuto

        override fun setDriveAutoTheme(enabled: Boolean) {
            driveAuto = enabled
        }

        override fun addListener(listener: () -> Unit) {
            synchronized(listeners) { listeners.add(listener) }
        }

        override fun removeListener(listener: () -> Unit) {
            synchronized(listeners) { listeners.remove(listener) }
        }

        private fun fire() {
            val snapshot = synchronized(listeners) { listeners.toList() }
            for (listener in snapshot) listener()
        }
    }

    private lateinit var store: FakeThemeStore

    @Before
    fun setUp() {
        store = FakeThemeStore()
        ThemeBus.init(store)
        ThemeBus.updateNight(false)
    }

    @After
    fun tearDown() {
        store.setThemeId(ThemeId.STOCK)
        ThemeBus.updateNight(false)
    }

    private fun activity(): AppCompatActivity =
        Robolectric.buildActivity(AppCompatActivity::class.java)
            .also { it.get().setTheme(R.style.AppTheme) }
            .create().get()

    private fun overlay(activity: AppCompatActivity): NightProjectionOverlay =
        NightProjectionOverlay(activity).also { overlay ->
            overlay.applyOptions(NightOverlayOptions())
            overlay.visibility = View.VISIBLE
            val dm = activity.resources.displayMetrics
            repeat(2) {
                overlay.measure(
                    View.MeasureSpec.makeMeasureSpec(dm.widthPixels, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(dm.heightPixels, View.MeasureSpec.EXACTLY),
                )
                overlay.layout(0, 0, dm.widthPixels, dm.heightPixels)
            }
        }

    private fun detailsView(overlay: NightProjectionOverlay): LinearLayout =
        overlay.findViewById(R.id.overlay_details)

    private fun detailsParams(overlay: NightProjectionOverlay): FrameLayout.LayoutParams =
        detailsView(overlay).layoutParams as FrameLayout.LayoutParams

    private fun text(overlay: NightProjectionOverlay, id: Int): TextView = overlay.findViewById(id)

    @Test
    fun `stock keeps the stock look`() {
        val overlay = overlay(activity())

        assertNull("STOCK has no pill background", detailsView(overlay).background)
        assertEquals("STOCK has no pill padding", 0, detailsView(overlay).paddingLeft)
        assertEquals("STOCK has no minimum pill width", 0, detailsView(overlay).minimumWidth)
        assertEquals(
            "the info rows keep the stock full width",
            FrameLayout.LayoutParams.MATCH_PARENT,
            detailsView(overlay).layoutParams.width,
        )
        assertEquals("the info rows stay centered", Gravity.CENTER, detailsParams(overlay).gravity)
        assertEquals(
            "the clock stays stock gray",
            Color.GRAY,
            text(overlay, R.id.overlay_clock).currentTextColor,
        )
    }

    @Test
    fun `a theme turns the info rows into a top centered pill`() {
        store.setThemeId(ThemeId.PASTEL)
        val overlay = overlay(activity())
        val tokens = ThemeBus.tokens()

        assertTrue("the pill has a background", detailsView(overlay).background is GradientDrawable)
        assertTrue("the pill is padded", detailsView(overlay).paddingLeft > 0)
        assertTrue("the pill has a minimum width", detailsView(overlay).minimumWidth > 0)
        assertEquals(
            "the pill is island-sized, not full width",
            FrameLayout.LayoutParams.WRAP_CONTENT,
            detailsView(overlay).layoutParams.width,
        )
        assertEquals(
            "the pill sits at the top, centered",
            Gravity.TOP or Gravity.CENTER_HORIZONTAL,
            detailsParams(overlay).gravity,
        )
        assertTrue("the pill is inset from the top", detailsParams(overlay).topMargin > 0)
        assertEquals(
            "the clock is the accent key value",
            tokens.accent,
            text(overlay, R.id.overlay_clock).currentTextColor,
        )
        assertEquals(
            "the track line is secondary text",
            tokens.textSecondary,
            text(overlay, R.id.overlay_title).currentTextColor,
        )
    }

    @Test
    fun `the ambient glow keeps the theme hue at a low alpha`() {
        store.setThemeId(ThemeId.ORGANIC)
        val tokens = ThemeBus.tokens()

        val idleCore = Color.alpha(ThemeAmbientFrame.coreColor(tokens, ThemeAmbientFrame.IDLE_PULSE))
        val peakCore = Color.alpha(ThemeAmbientFrame.coreColor(tokens, 1f))
        val peakHalo = Color.alpha(ThemeAmbientFrame.haloColor(tokens, 1f))

        assertTrue("the pulse brightens the core", peakCore > idleCore)
        assertTrue("the core stays low alpha", peakCore <= 120)
        assertTrue("the halo stays below the core", peakHalo < peakCore)
        assertEquals(
            "the glow keeps the palette hue",
            tokens.glow and 0x00FFFFFF,
            ThemeAmbientFrame.coreColor(tokens, 0.5f) and 0x00FFFFFF,
        )
    }

    @Test
    fun `switching back to stock restores the stock look`() {
        store.setThemeId(ThemeId.ORGANIC)
        val controller = Robolectric.buildActivity(AppCompatActivity::class.java)
        controller.get().setTheme(R.style.AppTheme)
        val activity = controller.create().get()
        val overlay = NightProjectionOverlay(activity)
        activity.setContentView(overlay)
        controller.start().resume().visible()
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue("attached overlay is themed", detailsView(overlay).background is GradientDrawable)

        store.setThemeId(ThemeId.STOCK)
        shadowOf(Looper.getMainLooper()).idle()

        assertNull("STOCK removes the pill", detailsView(overlay).background)
        assertEquals("STOCK centers the info rows again", Gravity.CENTER, detailsParams(overlay).gravity)
        assertEquals(
            "STOCK returns the clock to gray",
            Color.GRAY,
            text(overlay, R.id.overlay_clock).currentTextColor,
        )
        controller.destroy()
    }
}
