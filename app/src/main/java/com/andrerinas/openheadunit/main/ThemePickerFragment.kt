package com.andrerinas.openheadunit.main

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.widget.SwitchCompat
import androidx.fragment.app.Fragment
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.main.settings.SettingsDrawables
import com.andrerinas.openheadunit.main.settings.SettingsPalette
import com.andrerinas.openheadunit.theme.BuiltInThemes
import com.andrerinas.openheadunit.theme.ThemeAccess
import com.andrerinas.openheadunit.theme.ThemeColorMath
import com.andrerinas.openheadunit.theme.ThemeId
import com.andrerinas.openheadunit.theme.ThemeSpec
import com.andrerinas.openheadunit.theme.ThemeStore
import com.andrerinas.openheadunit.view.vehicle.VehicleGlyphView

/**
 * Full-screen theme picker: one card per [BuiltInThemes.ALL] palette with a live gradient
 * preview, the palette accent dot and an accent border on the selected card.
 *
 * Every control writes through [ThemeAccess.store]; this screen never touches preferences.
 * The layout is built in code (no XML) so the slice owns exactly one fragment file.
 */
class ThemePickerFragment : Fragment() {

    companion object {
        const val TAG = "ThemePickerFragment"

        private const val HUE_RANGE = 180
        private const val SWATCH_HEIGHT_DP = 48
        private const val ACCENT_DOT_DP = 12
        private const val GLYPH_PREVIEW_DP = 160
    }

    private lateinit var store: ThemeStore
    private lateinit var palette: SettingsPalette

    private val cards = LinkedHashMap<ThemeId, CardViews>()
    private var selectedId = ThemeId.STOCK
    private var hueShift = 0
    private var isTrackingHue = false

    private lateinit var hueSeek: SeekBar
    private lateinit var hueValue: TextView
    private lateinit var autoSwitch: SwitchCompat
    private lateinit var ambientSwitch: SwitchCompat
    private lateinit var driveSwitch: SwitchCompat

    private val storeListener: () -> Unit = {
        view?.post { syncFromStore() }
    }

    private data class CardViews(
        val spec: ThemeSpec,
        val root: View,
        val check: ImageView,
        val dot: View
    )

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        palette = SettingsPalette.from(requireContext())
        store = ThemeAccess.store(requireContext())
        selectedId = store.themeId()
        hueShift = store.accentHueShift().coerceIn(-HUE_RANGE, HUE_RANGE)
        return buildScreen()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        store.addListener(storeListener)
        requireActivity().onBackPressedDispatcher.addCallback(
            viewLifecycleOwner,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    close()
                }
            }
        )
    }

    override fun onDestroyView() {
        store.removeListener(storeListener)
        cards.clear()
        super.onDestroyView()
    }

    // ---------------------------------------------------------------------------------------
    // Screen construction
    // ---------------------------------------------------------------------------------------

    private fun buildScreen(): View {
        val ctx = requireContext()
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(palette.surface)
        }

        val toolbar = MaterialToolbar(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                actionBarHeight(ctx)
            )
            title = ctx.getString(R.string.onb_appearance_theme_label)
            navigationIcon = SettingsDrawables.tinted(ctx, R.drawable.ic_arrow_back_white, palette.onSurface)
            navigationContentDescription = "Back"
            setNavigationOnClickListener { close() }
            setTitleTextColor(palette.onSurface)
        }
        root.addView(toolbar)

        val scroll = ScrollView(ctx).apply {
            isFillViewport = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            isVerticalScrollBarEnabled = true
        }
        val content = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(24))
        }
        scroll.addView(content, android.widget.FrameLayout.LayoutParams(
            android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
            android.widget.FrameLayout.LayoutParams.WRAP_CONTENT
        ))
        root.addView(scroll)

        content.addView(label(
            "Choose a look. Tap a card to apply it everywhere.",
            14f,
            palette.onSurfaceVariant
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        })

        val glyphPreview = VehicleGlyphView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(GLYPH_PREVIEW_DP)
            ).apply { bottomMargin = dp(16) }
            contentDescription = "Live vehicle glyph preview"
        }
        content.addView(glyphPreview)

        for (spec in BuiltInThemes.ALL) {
            content.addView(buildCard(spec))
        }

        content.addView(buildSectionTitle("Adjustments"))
        content.addView(buildHueCard())
        content.addView(buildSwitchCard(
            "Auto day / night",
            "Follow the app's night detection for day and night palettes.",
            store.autoSwitch(),
            register = { autoSwitch = it }
        ) { enabled -> store.setAutoSwitch(enabled) })
        content.addView(buildSwitchCard(
            "Live ambient",
            "Let the ambient glow pulse and react to live state.",
            store.liveAmbient(),
            register = { ambientSwitch = it }
        ) { enabled -> store.setLiveAmbient(enabled) })
        content.addView(buildSwitchCard(
            "Drive-aware theme",
            "Switch to the night palette while the car is moving; restore it when parked.",
            store.driveAutoTheme(),
            register = { driveSwitch = it }
        ) { enabled -> store.setDriveAutoTheme(enabled) })
        content.addView(buildResetButton())

        return root
    }

    private fun buildCard(spec: ThemeSpec): View {
        val ctx = requireContext()
        val selected = spec.id == selectedId

        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            isClickable = true
            isFocusable = true
            background = cardBackground(spec, selected)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
            setOnClickListener {
                store.setThemeId(spec.id)
                selectedId = spec.id
                refreshCards()
            }
        }

        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(label(spec.displayName, 18f, palette.onSurface, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        val check = ImageView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(dp(24), dp(24))
            setImageDrawable(
                SettingsDrawables.tinted(
                    ctx,
                    R.drawable.ic_check,
                    accentFor(spec, selected)
                )
            )
            contentDescription = "Selected"
            visibility = if (selected) View.VISIBLE else View.INVISIBLE
        }
        header.addView(check)
        card.addView(header)

        val swatch = View(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(SWATCH_HEIGHT_DP)
            ).apply { topMargin = dp(12) }
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(spec.day.gradientStart, spec.day.gradientEnd)
            ).apply {
                cornerRadius = dpF(spec.day.cornerRadiusDp)
            }
            contentDescription = spec.displayName + " gradient preview"
        }
        card.addView(swatch)

        val accentRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }
        val dot = View(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(dp(ACCENT_DOT_DP), dp(ACCENT_DOT_DP)).apply {
                rightMargin = dp(8)
            }
            background = oval(accentFor(spec, selected))
            contentDescription = "Accent color"
        }
        accentRow.addView(dot)
        accentRow.addView(label("Accent", 14f, palette.onSurfaceVariant))
        card.addView(accentRow)

        cards[spec.id] = CardViews(spec, card, check, dot)
        return card
    }

    private fun buildSectionTitle(title: String): TextView =
        label(title, 16f, palette.onSurface, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
                bottomMargin = dp(12)
            }
        }

    private fun buildHueCard(): View {
        val ctx = requireContext()
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = roundedRect(palette.container, palette.outlineVariant, 1, dpF(16))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }

        val titleRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(label("Accent hue", 16f, palette.onSurface).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        hueValue = label(hueLabel(hueShift), 14f, palette.primary)
        titleRow.addView(hueValue)
        card.addView(titleRow)

        hueSeek = SeekBar(ctx).apply {
            max = HUE_RANGE * 2
            progress = hueShift + HUE_RANGE
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val degrees = progress - HUE_RANGE
                    hueValue.text = hueLabel(degrees)
                    if (fromUser) {
                        cards[selectedId]?.let { cardViews ->
                            cardViews.dot.background = oval(
                                ThemeColorMath.hueShift(cardViews.spec.day.accent, degrees)
                            )
                            cardViews.root.background = cardBackground(
                                cardViews.spec,
                                selected = true,
                                hue = degrees
                            )
                        }
                    }
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {
                    isTrackingHue = true
                }

                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    isTrackingHue = false
                    hueShift = (seekBar?.progress ?: (hueShift + HUE_RANGE)) - HUE_RANGE
                    store.setAccentHueShift(hueShift)
                    refreshCards()
                }
            })
        }
        card.addView(hueSeek)

        val rangeRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        rangeRow.addView(label("-180", 12f, palette.onSurfaceVariant).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        rangeRow.addView(label("0", 12f, palette.onSurfaceVariant).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            gravity = Gravity.CENTER_HORIZONTAL
        })
        rangeRow.addView(label("+180", 12f, palette.onSurfaceVariant).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            gravity = Gravity.END
        })
        card.addView(rangeRow)

        return card
    }

    private fun buildSwitchCard(
        title: String,
        description: String,
        checked: Boolean,
        register: (SwitchCompat) -> Unit = {},
        onChange: (Boolean) -> Unit
    ): View {
        val ctx = requireContext()
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = roundedRect(palette.container, palette.outlineVariant, 1, dpF(16))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }

        val textColumn = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        textColumn.addView(label(title, 16f, palette.onSurface))
        textColumn.addView(label(description, 14f, palette.onSurfaceVariant).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(2) }
        })
        card.addView(textColumn)

        val switch = SwitchCompat(ctx).apply {
            trackDrawable = SettingsDrawables.switchTrack(ctx, palette)
            thumbDrawable = SettingsDrawables.switchThumb(ctx, palette)
            trackTintList = null
            thumbTintList = null
            isChecked = checked
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dp(12) }
            setOnCheckedChangeListener { _, value -> onChange(value) }
        }
        card.addView(switch)
        register(switch)

        // The whole row is the touch target, like the settings screen's toggle rows.
        card.setOnClickListener { switch.toggle() }
        return card
    }

    private fun buildResetButton(): View {
        val ctx = requireContext()
        return MaterialButton(
            ctx,
            null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle
        ).apply {
            text = "Reset to Stock"
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
            backgroundTintList = ColorStateList.valueOf(palette.surface)
            setTextColor(palette.primary)
            strokeColor = ColorStateList.valueOf(palette.outline)
            setOnClickListener {
                store.setThemeId(ThemeId.STOCK)
                store.setAccentHueShift(0)
                selectedId = ThemeId.STOCK
                hueShift = 0
                hueSeek.progress = HUE_RANGE
                hueValue.text = hueLabel(0)
                refreshCards()
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // State
    // ---------------------------------------------------------------------------------------

    private fun syncFromStore() {
        if (view == null) return
        val id = store.themeId()
        val hue = store.accentHueShift().coerceIn(-HUE_RANGE, HUE_RANGE)
        val selectionChanged = id != selectedId
        selectedId = id
        hueShift = hue

        if (!isTrackingHue) {
            hueSeek.progress = hue + HUE_RANGE
            hueValue.text = hueLabel(hue)
        }
        autoSwitch.isChecked = store.autoSwitch()
        ambientSwitch.isChecked = store.liveAmbient()
        if (selectionChanged) refreshCards()
        driveSwitch.isChecked = store.driveAutoTheme()
    }

    private fun refreshCards() {
        for ((id, cardViews) in cards) {
            val selected = id == selectedId
            cardViews.root.background = cardBackground(cardViews.spec, selected)
            cardViews.check.visibility = if (selected) View.VISIBLE else View.INVISIBLE
            cardViews.check.setImageDrawable(
                SettingsDrawables.tinted(
                    requireContext(),
                    R.drawable.ic_check,
                    accentFor(cardViews.spec, selected)
                )
            )
            cardViews.dot.background = oval(accentFor(cardViews.spec, selected))
        }
    }

    private fun close() {
        if (!parentFragmentManager.popBackStackImmediate(TAG, 0)) {
            parentFragmentManager.beginTransaction().remove(this).commit()
        }
    }

    // ---------------------------------------------------------------------------------------
    // Drawing helpers
    // ---------------------------------------------------------------------------------------

    private fun cardBackground(
        spec: ThemeSpec,
        selected: Boolean,
        hue: Int = hueShift
    ): Drawable {
        val stroke = if (selected) {
            ThemeColorMath.hueShift(spec.day.accent, hue)
        } else {
            palette.outlineVariant
        }
        val width = if (selected) dp(2) else dp(1)
        return pressableRect(
            palette.container,
            stroke,
            width,
            dpF(spec.day.cornerRadiusDp)
        )
    }

    private fun accentFor(spec: ThemeSpec, selected: Boolean): Int =
        if (selected) ThemeColorMath.hueShift(spec.day.accent, hueShift) else spec.day.accent

    private fun roundedRect(
        fill: Int,
        strokeColor: Int?,
        strokeWidthPx: Int,
        radiusPx: Float
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(fill)
        cornerRadius = radiusPx
        if (strokeColor != null && strokeWidthPx > 0) setStroke(strokeWidthPx, strokeColor)
    }

    private fun pressableRect(
        fill: Int,
        strokeColor: Int?,
        strokeWidthPx: Int,
        radiusPx: Float
    ): Drawable = StateListDrawable().apply {
        addState(
            intArrayOf(android.R.attr.state_pressed),
            roundedRect(
                ThemeColorMath.blend(fill, palette.onSurface, 0.08f),
                strokeColor,
                strokeWidthPx,
                radiusPx
            )
        )
        addState(intArrayOf(), roundedRect(fill, strokeColor, strokeWidthPx, radiusPx))
    }

    private fun oval(color: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
    }

    private fun label(
        text: String,
        sizeSp: Float,
        color: Int,
        bold: Boolean = false
    ): TextView = TextView(requireContext()).apply {
        this.text = text
        textSize = sizeSp
        setTextColor(color)
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }

    private fun hueLabel(degrees: Int): String {
        val sign = if (degrees > 0) "+" else ""
        return "$sign$degrees°"
    }

    private fun actionBarHeight(context: Context): Int {
        val value = TypedValue()
        context.theme.resolveAttribute(android.R.attr.actionBarSize, value, true)
        return TypedValue.complexToDimensionPixelSize(value.data, context.resources.displayMetrics)
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun dpF(value: Number): Float =
        value.toFloat() * resources.displayMetrics.density
}
