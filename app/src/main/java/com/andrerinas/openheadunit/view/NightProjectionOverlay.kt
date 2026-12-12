package com.andrerinas.openheadunit.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.appcompat.widget.AppCompatImageView
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.graphics.toColorInt
import androidx.core.view.isVisible
import androidx.core.widget.TextViewCompat
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.aap.NightOverlayDistance
import com.andrerinas.openheadunit.aap.NightOverlayOptions
import com.andrerinas.openheadunit.aap.NightOverlayRows
import com.andrerinas.openheadunit.aap.NightOverlaySizes
import com.andrerinas.openheadunit.aap.NightOverlayState
import com.andrerinas.openheadunit.theme.BuiltInThemes
import com.andrerinas.openheadunit.theme.OrganicPulse
import com.andrerinas.openheadunit.theme.ThemeAccess
import com.andrerinas.openheadunit.theme.ThemeBus
import com.andrerinas.openheadunit.theme.ThemeId
import com.andrerinas.openheadunit.theme.ThemeStore
import com.andrerinas.openheadunit.theme.ThemeTokens
import java.util.Date

/** Covers the picture without hiding or detaching the decoder's surface. */
class NightProjectionOverlay(context: Context) : FrameLayout(context) {
    private val debugNavLayoutColors = false

    // Per-text scale knobs, all set from the text size option.
    private var scaleClock = 1.0f
    private var scaleDistance = 1.0f
    private var scaleManeuverTextFallback = 1.0f
    private var scaleRoad = 1.0f
    private var scaleExtraInfo = 1.0f
    private var scaleTrackTitle = 1.0f

    private var options = NightOverlayOptions()
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var clock: AppCompatTextView
    private lateinit var maneuverIcon: AppCompatImageView
    private lateinit var maneuverTextFallback: AppCompatTextView
    private lateinit var distance: AppCompatTextView
    private lateinit var road: AppCompatTextView
    private lateinit var extraInfo: AppCompatTextView
    private lateinit var title: AppCompatTextView
    private lateinit var topRow: LinearLayout
    private lateinit var topInfoColumn: LinearLayout
    private lateinit var maneuverBlock: LinearLayout
    private lateinit var navRow: LinearLayout
    private var configuredWidth = 0
    private var configuredHeight = 0

    /** The navigation row shows: it gets the room, the clock and the track shrink. */
    private var navigationShown = false
    private lateinit var details: LinearLayout
    private val clockTick = object : Runnable {
        override fun run() {
            handler.removeCallbacks(this)
            if (!isShown) return
            clock.text = DateFormat.getTimeFormat(context).format(Date())
            handler.postDelayed(this, 60_000L - System.currentTimeMillis() % 60_000L)
        }
    }

    // ---- Themed chrome: a Super Island pill and an ambient edge glow. STOCK never touches these. ----

    /** Non-null only while a non-STOCK theme is active; null keeps the stock rendering untouched. */
    private var themeTokens: ThemeTokens? = null

    /** True once the stock views were restyled, so a switch back to STOCK can restore them. */
    private var chromeThemed = false
    private var themeOrganic = false
    private var themeLiveAmbient = false
    private var themeMotionScale = 1f
    private var themeStore: ThemeStore? = null
    private var attached = false

    /** Corrected by onWindowVisibilityChanged; a view that is attached to a window is visible first. */
    private var windowVisible = true
    private var ambientTicking = false

    /** 0..1 glow strength from OrganicPulse; the idle value when the pulse is off. */
    private var glowPulse = ThemeAmbientFrame.IDLE_PULSE
    private val ambientPaint = Paint()
    private val ambientBounds = RectF()

    /** Last distance warning color, so a themed accent never masks a turn warning. */
    private var distanceWarningColor: Int? = null

    private val themeChangeTick = Runnable {
        if (attached) refreshThemeChrome()
    }

    /** ThemeBus may notify from any thread; every change is funnelled onto the main thread. */
    private val themeListener: (ThemeTokens) -> Unit = { handler.post(themeChangeTick) }

    /**
     * Slow glow pulse for organic themes, one tick every ~250 ms scaled by motionScale.
     * Plain Handler.postDelayed: the same primitive as the clock tick, no new threading.
     */
    private val ambientTick = object : Runnable {
        override fun run() {
            handler.removeCallbacks(this)
            if (!ambientActive()) {
                ambientTicking = false
                glowPulse = ThemeAmbientFrame.IDLE_PULSE
                invalidate()
                return
            }
            glowPulse = OrganicPulse.intensity(SystemClock.uptimeMillis())
            invalidate()
            handler.postDelayed(this, ambientTickMs())
        }
    }

    init {
        setBackgroundColor(Color.BLACK)
        isClickable = true
        isFocusable = true
        contentDescription = context.getString(R.string.night_overlay_dismiss)
        visibility = GONE
        LayoutInflater.from(context).inflate(R.layout.night_projection_overlay, this, true)
        bindViews()
        configureStaticViewStyles()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            // Above the performance HUD as well as all projection backends.
            elevation = 201f
        }
        applyDebugNavColors()
        // STOCK (or a ThemeBus that is not initialized yet) returns without touching a view.
        refreshThemeChrome()
        setOnClickListener { hide() }
    }

    private fun bindViews() {
        details = findViewById(R.id.overlay_details)
        clock = findViewById(R.id.overlay_clock)
        navRow = findViewById(R.id.overlay_nav_row)
        maneuverBlock = findViewById(R.id.overlay_maneuver_block)
        topRow = findViewById(R.id.overlay_top_row)
        maneuverIcon = findViewById(R.id.overlay_maneuver_icon)
        maneuverTextFallback = findViewById(R.id.overlay_maneuver_text_fallback)
        topInfoColumn = findViewById(R.id.overlay_top_info_column)
        distance = findViewById(R.id.overlay_distance)
        road = findViewById(R.id.overlay_road)
        extraInfo = findViewById(R.id.overlay_extra_info)
        title = findViewById(R.id.overlay_title)
    }

    private fun configureStaticViewStyles() {
        val labels = listOf(
            clock, maneuverTextFallback, distance, road, extraInfo, title,
        )
        labels.forEach(::setupLabel)

        maneuverIcon.apply {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            scaleType = ImageView.ScaleType.FIT_CENTER
            setColorFilter(Color.GRAY)
            visibility = GONE
        }
        maneuverTextFallback.apply {
            setTypeface(typeface, Typeface.BOLD)
            visibility = GONE
        }
        distance.apply {
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
        }
        road.gravity = Gravity.START or Gravity.CENTER_VERTICAL
        extraInfo.gravity = Gravity.START or Gravity.CENTER_VERTICAL
        navRow.visibility = GONE
    }

    private fun applyDebugNavColors() {
        if (!debugNavLayoutColors) return
        navRow.setBackgroundColor(Color.parseColor("#33FF1744"))
        maneuverBlock.setBackgroundColor(Color.parseColor("#332196F3"))
        topRow.setBackgroundColor(Color.parseColor("#334CAF50"))
        topInfoColumn.setBackgroundColor(Color.parseColor("#33FFC107"))

        distance.setBackgroundColor(Color.parseColor("#3340C4FF"))
        road.setBackgroundColor(Color.parseColor("#334DFF88"))
        extraInfo.setBackgroundColor(Color.parseColor("#33FFD54F"))
    }

    private fun setupLabel(view: AppCompatTextView) {
        view.setTextColor(Color.GRAY)
        view.gravity = Gravity.CENTER
        view.maxLines = 1
        view.ellipsize = TextUtils.TruncateAt.END
        view.includeFontPadding = false
        view.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun show() {
        visibility = VISIBLE
        bringToFront()
        clockTick.run()
        syncAmbientTicker()
    }

    /** Called after the overlay hides, so a paused dimmer can come back. */
    var onHidden: (() -> Unit)? = null

    fun hide() {
        visibility = GONE
        handler.removeCallbacks(clockTick)
        stopAmbientTicker()
        onHidden?.invoke()
    }

    fun applyOptions(newOptions: NightOverlayOptions) {
        options = newOptions
        val scale = newOptions.textScale
        scaleClock = scale
        scaleDistance = scale
        scaleManeuverTextFallback = scale
        scaleRoad = scale
        scaleExtraInfo = scale
        scaleTrackTitle = scale
        setBackgroundColor(newOptions.backgroundColor)
        updateTextSizes()
    }

    fun render(content: NightOverlayState.Content) {
        val rows = NightOverlayRows.select(content, options)
        clock.isVisible = NightOverlayRows.Row.CLOCK in rows
        val navigation = content.navigation
        val iconRes = navigation?.icon?.let(::iconFor)
        maneuverIcon.isVisible = iconRes != null
        if (iconRes != null) {
            maneuverIcon.setImageResource(iconRes)
        }
        maneuverTextFallback.text = navigation?.maneuver.orEmpty()
        maneuverTextFallback.isVisible = iconRes == null && maneuverTextFallback.text.isNotBlank()
        distance.text = formatDistanceWithTime(
            navigation?.distanceMeters,
            navigation?.timeToManeuverSeconds,
        )
        distanceWarningColor = when {
            isSecondWarning(navigation?.distanceMeters, navigation?.timeToManeuverSeconds) ->
                "#FF1744".toColorInt()

            isFirstWarning(navigation?.distanceMeters, navigation?.timeToManeuverSeconds) ->
                "#FFB000".toColorInt()

            else -> null
        }
        // A turn warning keeps its own color in every theme; the theme only colors the calm state.
        distance.setTextColor(distanceWarningColor ?: themeTokens?.accent ?: Color.GRAY)
        distance.isVisible = distance.text.isNotBlank()

        road.text = navigation?.road.orEmpty()
        road.isVisible = road.text.isNotBlank()
        extraInfo.text = navigation?.details.orEmpty()
        extraInfo.isVisible = extraInfo.text.isNotBlank()
        topRow.isVisible = maneuverIcon.isVisible || maneuverTextFallback.isVisible ||
            distance.isVisible || road.isVisible || extraInfo.isVisible
        maneuverBlock.isVisible = topRow.isVisible || road.isVisible || extraInfo.isVisible
        navRow.isVisible = maneuverBlock.isVisible && NightOverlayRows.Row.NAVIGATION in rows
        if (navRow.isVisible != navigationShown) {
            navigationShown = navRow.isVisible
            updateTextSizes()
        }

        title.text =
            listOf(content.title, content.artist).filter { it.isNotBlank() }.joinToString(" - ")
        title.isVisible = NightOverlayRows.Row.TRACK in rows && title.text.isNotBlank()
    }

    fun updateTextSizes() {
        configuredWidth = 0
        configuredHeight = 0
        requestLayout()
    }

    private fun configureTextSizes(width: Int, height: Int) {
        val density = resources.displayMetrics.density
        val shorterSide = minOf(width, height)
        val shorterDp = shorterSide / density
        // One scale drives every text, so any of the knobs stands for the text size option.
        val sizes = NightOverlaySizes.of(
            shorterDp, scaleClock, navigationShown,
            widthDp = width / density,
            distanceWidthDp = distanceWidthDp(density),
        )
        val iconSize = (sizes.iconDp * density).toInt()
        val padding = (NightOverlaySizes.paddingDp(shorterDp) * density).toInt()
        val tinyGap = (NightOverlaySizes.GAP_DP * density).toInt()
        val topInfoWidth = (
            width - (padding * 2) - iconSize - (tinyGap * 4)
            ).coerceAtLeast((120f * density).toInt())
        clock.layoutParams = LinearLayout.LayoutParams(
            LayoutParams.MATCH_PARENT,
            LayoutParams.WRAP_CONTENT,
        )
        details.layoutParams = LayoutParams(
            LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER,
        ).apply {
            leftMargin = padding
            rightMargin = padding
        }
        navRow.layoutParams = LinearLayout.LayoutParams(
            LayoutParams.MATCH_PARENT,
            LayoutParams.WRAP_CONTENT,
        ).apply {
            topMargin = tinyGap * 3
        }
        maneuverBlock.layoutParams = LinearLayout.LayoutParams(
            LayoutParams.WRAP_CONTENT,
            LayoutParams.WRAP_CONTENT,
        ).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        }
        topRow.layoutParams =
            LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
        maneuverIcon.layoutParams = LinearLayout.LayoutParams(iconSize, iconSize).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1) {
                marginEnd = tinyGap
            }
        }
        maneuverTextFallback.layoutParams = LinearLayout.LayoutParams(
            LayoutParams.WRAP_CONTENT,
            iconSize,
        ).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1) {
                marginEnd = tinyGap
            }
        }
        topInfoColumn.layoutParams = LinearLayout.LayoutParams(
            LayoutParams.WRAP_CONTENT,
            LayoutParams.WRAP_CONTENT,
        )
        // The fallback text takes the icon's place, so it gets the icon's width at most.
        maneuverTextFallback.maxWidth = iconSize
        distance.maxWidth = topInfoWidth
        road.maxWidth = topInfoWidth
        extraInfo.maxWidth = topInfoWidth
        distance.layoutParams = LinearLayout.LayoutParams(
            LayoutParams.WRAP_CONTENT,
            LayoutParams.WRAP_CONTENT,
        ).apply {
            bottomMargin = tinyGap / 2
        }
        road.layoutParams = LinearLayout.LayoutParams(
            LayoutParams.WRAP_CONTENT,
            LayoutParams.WRAP_CONTENT,
        ).apply {
            bottomMargin = tinyGap / 2
        }
        extraInfo.layoutParams = LinearLayout.LayoutParams(
            LayoutParams.WRAP_CONTENT,
            LayoutParams.WRAP_CONTENT,
        )
        title.layoutParams = LinearLayout.LayoutParams(
            LayoutParams.MATCH_PARENT,
            LayoutParams.WRAP_CONTENT,
        ).apply {
            topMargin = tinyGap * 3
        }
        setFixedTextSize(clock, sizes.clockSp)
        setFixedTextSize(distance, sizes.distanceSp)
        setFixedTextSize(maneuverTextFallback, sizes.maneuverFallbackSp)
        setFixedTextSize(road, sizes.roadSp)
        setFixedTextSize(extraInfo, sizes.extraInfoSp)
        setFixedTextSize(title, sizes.titleSp)
        // The pill layout is decided after the stock layout params above; STOCK leaves them as-is.
        if (themeTokens != null) details.layoutParams = themedDetailsParams(density)
    }

    /**
     * Width in dp of the widest distance string at a given text size in sp, with the distance's own
     * font: the widest of each format of [NightOverlayDistance] ("888 m", "88.8 km", "888 km" in the
     * device locale). The size goes through the same sp conversion as the distance itself, so the
     * system font size counts, also where it scales text non-linearly (Android 14 and later).
     */
    private fun distanceWidthDp(density: Float): (Float) -> Float {
        val paint = TextPaint(distance.paint)
        val samples = listOf(888, 88_800, 888_000).map(::formatDistance)
        val metrics = resources.displayMetrics
        return { sp ->
            paint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, metrics)
            samples.maxOf { paint.measureText(it) } / density
        }
    }

    private fun formatDistance(meters: Int): String = NightOverlayDistance.format(context, meters)

    private fun formatManeuverTime(seconds: Int): String {
        return if (seconds < 60) "$seconds s" else {
            val minutes = seconds / 60
            "${minutes} min"
        }
    }

    private fun formatDistanceWithTime(distanceMeters: Int?, timeToManeuverSeconds: Int?): String {
        val distanceText = distanceMeters?.let(::formatDistance).orEmpty()
        //val timeText = timeToManeuverSeconds?.takeIf { it >= 0 }?.let(::formatManeuverTime)
        return when {
            distanceText.isBlank() -> ""
            // timeText == null -> distanceText
            //else -> "$distanceText ($timeText)"
            else -> distanceText
        }
    }

    private fun isFirstWarning(distanceMeters: Int?, timeToManeuverSeconds: Int?): Boolean {
        val byTime = timeToManeuverSeconds?.let { it in 0..20 } ?: false
        val byDistance = distanceMeters?.let { it in 0..500 } ?: false
        return byTime || byDistance
    }

    private fun isSecondWarning(distanceMeters: Int?, timeToManeuverSeconds: Int?): Boolean {
        val byTime = timeToManeuverSeconds?.let { it in 0..10 } ?: false
        val byDistance = distanceMeters?.let { it in 0..200 } ?: false
        return byTime || byDistance
    }

    private fun iconFor(icon: NightOverlayState.NavigationIcon): Int {
        return when (icon) {
            NightOverlayState.NavigationIcon.DEPART -> R.drawable.ic_nav_depart
            NightOverlayState.NavigationIcon.STRAIGHT -> R.drawable.ic_nav_straight
            NightOverlayState.NavigationIcon.TURN_SLIGHT_LEFT -> R.drawable.ic_nav_turn_slight_left
            NightOverlayState.NavigationIcon.TURN_LEFT -> R.drawable.ic_nav_turn_left
            NightOverlayState.NavigationIcon.TURN_SHARP_LEFT -> R.drawable.ic_nav_turn_sharp_left
            NightOverlayState.NavigationIcon.U_TURN_LEFT -> R.drawable.ic_nav_u_turn_left
            NightOverlayState.NavigationIcon.RAMP_LEFT -> R.drawable.ic_nav_ramp_left
            NightOverlayState.NavigationIcon.FORK_LEFT -> R.drawable.ic_nav_fork_left
            NightOverlayState.NavigationIcon.MERGE -> R.drawable.ic_nav_merge
            NightOverlayState.NavigationIcon.ROUNDABOUT -> R.drawable.ic_nav_roundabout
            NightOverlayState.NavigationIcon.TURN_SLIGHT_RIGHT -> R.drawable.ic_nav_turn_slight_right
            NightOverlayState.NavigationIcon.TURN_RIGHT -> R.drawable.ic_nav_turn_right
            NightOverlayState.NavigationIcon.TURN_SHARP_RIGHT -> R.drawable.ic_nav_turn_sharp_right
            NightOverlayState.NavigationIcon.U_TURN_RIGHT -> R.drawable.ic_nav_u_turn_right
            NightOverlayState.NavigationIcon.RAMP_RIGHT -> R.drawable.ic_nav_ramp_right
            NightOverlayState.NavigationIcon.FORK_RIGHT -> R.drawable.ic_nav_fork_right
            NightOverlayState.NavigationIcon.FERRY_BOAT -> R.drawable.ic_nav_ferry_boat
            NightOverlayState.NavigationIcon.FERRY_TRAIN -> R.drawable.ic_nav_ferry_train
            NightOverlayState.NavigationIcon.DESTINATION -> R.drawable.ic_nav_destination
        }
    }

    // ---- Themed chrome: Super Island pill, ambient edge glow, organic pulse. ----

    /**
     * The active theme tokens, or null for STOCK and for a ThemeBus that was never initialized.
     * Every themed code path starts with this guard, so the stock overlay is never restyled.
     */
    private fun themedTokens(): ThemeTokens? {
        if (!ThemeBus.isInitialized()) return null
        if (ThemeBus.themeId() == ThemeId.STOCK) return null
        return ThemeBus.tokens()
    }

    /**
     * Applies the current theme, or restores the stock look after a switch back to STOCK.
     * With STOCK and nothing ever themed this returns before touching a single view.
     */
    private fun refreshThemeChrome() {
        val tokens = themedTokens()
        if (tokens == null && !chromeThemed) return
        themeTokens = tokens
        if (tokens == null) {
            themeOrganic = false
            themeLiveAmbient = false
            themeMotionScale = 1f
            chromeThemed = false
            applyStockChrome()
            stopAmbientTicker()
            return
        }
        val spec = BuiltInThemes.byId(ThemeBus.themeId())
        themeOrganic = spec.organic
        themeMotionScale = tokens.motionScale
        // liveAmbient is persisted in ThemeAccess; ThemeBus exposes no read for it.
        themeLiveAmbient = spec.organic && liveAmbientEnabled()
        chromeThemed = true
        applyThemedChrome(tokens)
        syncAmbientTicker()
        invalidate()
    }

    /** The user's ambient-motion switch, read once per theme refresh, never per frame. */
    private fun liveAmbientEnabled(): Boolean {
        val known = themeStore
        if (known != null) return known.liveAmbient()
        val appContext = context.applicationContext ?: context
        val store = ThemeAccess.store(appContext)
        themeStore = store
        return store.liveAmbient()
    }

    /** Restyles the info rows into a top-centered rounded pill in the theme's colors. */
    private fun applyThemedChrome(tokens: ThemeTokens) {
        val density = resources.displayMetrics.density
        val pill = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(tokens.surfaceElevated)
            cornerRadius = ThemeAmbientFrame.radiusPx(tokens, density)
            setStroke(
                maxOf(1, (density * 0.5f).toInt()),
                ThemeAmbientFrame.withAlpha(tokens.accent, PILL_BORDER_ALPHA),
            )
        }
        details.background = pill
        val horizontal = (PILL_PADDING_H_DP * density).toInt()
        val vertical = (PILL_PADDING_V_DP * density).toInt()
        details.setPadding(horizontal, vertical, horizontal, vertical)
        details.minimumWidth = (PILL_MIN_WIDTH_DP * density).toInt()
        details.layoutParams = themedDetailsParams(density)
        // Key values in the accent, the supporting lines quiet; warnings keep their own color.
        clock.setTextColor(tokens.accent)
        maneuverTextFallback.setTextColor(tokens.accent)
        distance.setTextColor(distanceWarningColor ?: tokens.accent)
        road.setTextColor(tokens.textSecondary)
        extraInfo.setTextColor(tokens.textSecondary)
        title.setTextColor(tokens.textSecondary)
        maneuverIcon.setColorFilter(tokens.accent)
        details.requestLayout()
    }

    /** Puts every stock style back, for a switch from a theme to STOCK while the overlay is open. */
    private fun applyStockChrome() {
        val density = resources.displayMetrics.density
        details.background = null
        details.setPadding(0, 0, 0, 0)
        details.minimumWidth = 0
        val widthPx = if (configuredWidth > 0) configuredWidth else resources.displayMetrics.widthPixels
        val heightPx = if (configuredHeight > 0) configuredHeight else resources.displayMetrics.heightPixels
        val padding = (NightOverlaySizes.paddingDp(minOf(widthPx, heightPx) / density) * density).toInt()
        details.layoutParams = LayoutParams(
            LayoutParams.MATCH_PARENT,
            LayoutParams.WRAP_CONTENT,
            Gravity.CENTER,
        ).apply {
            leftMargin = padding
            rightMargin = padding
        }
        clock.setTextColor(Color.GRAY)
        maneuverTextFallback.setTextColor(Color.GRAY)
        distance.setTextColor(distanceWarningColor ?: Color.GRAY)
        road.setTextColor(Color.GRAY)
        extraInfo.setTextColor(Color.GRAY)
        title.setTextColor(Color.GRAY)
        maneuverIcon.setColorFilter(Color.GRAY)
        details.requestLayout()
    }

    /** Top-centered pill layout: wrap width so it stays island-sized, same text room as stock. */
    private fun themedDetailsParams(density: Float): LayoutParams {
        val params = LayoutParams(
            LayoutParams.WRAP_CONTENT,
            LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL,
        )
        val side = (PILL_SIDE_MARGIN_DP * density).toInt()
        params.leftMargin = side
        params.rightMargin = side
        val heightPx = when {
            configuredHeight > 0 -> configuredHeight
            height > 0 -> height
            else -> 0
        }
        params.topMargin = if (heightPx > 0) {
            maxOf((heightPx * PILL_TOP_SHARE).toInt(), (PILL_TOP_MIN_DP * density).toInt())
        } else {
            (PILL_TOP_MIN_DP * 2 * density).toInt()
        }
        return params
    }

    /** True only while an organic theme with live ambient motion is actually on screen. */
    private fun ambientActive(): Boolean =
        chromeThemed && themeTokens != null && themeOrganic && themeLiveAmbient &&
            themeMotionScale > 0f && attached && windowVisible && isShown

    /** One glow tick, scaled by the theme's motionScale (0 means the pulse is off entirely). */
    private fun ambientTickMs(): Long =
        (AMBIENT_TICK_MS * themeMotionScale).toLong()
            .coerceIn(MIN_AMBIENT_TICK_MS, MAX_AMBIENT_TICK_MS)

    /** Starts the glow tick once when it should run; stops it in every other state. */
    private fun syncAmbientTicker() {
        if (!ambientActive()) {
            stopAmbientTicker()
            return
        }
        if (ambientTicking) return
        ambientTicking = true
        handler.removeCallbacks(ambientTick)
        handler.post(ambientTick)
    }

    private fun stopAmbientTicker() {
        val wasTicking = ambientTicking
        ambientTicking = false
        handler.removeCallbacks(ambientTick)
        if (wasTicking) {
            glowPulse = ThemeAmbientFrame.IDLE_PULSE
            invalidate()
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        // STOCK: themeTokens stays null, so not a single extra pixel is painted over the stock look.
        val tokens = themeTokens
        if (tokens != null) {
            // Under the children, above the black backdrop: the pill always reads over the glow.
            ThemeAmbientFrame.draw(
                canvas,
                tokens,
                resources.displayMetrics.density,
                glowPulse,
                ambientPaint,
                ambientBounds,
            )
        }
        super.dispatchDraw(canvas)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val availableWidth = MeasureSpec.getSize(widthMeasureSpec)
        val availableHeight = MeasureSpec.getSize(heightMeasureSpec)
        if (availableWidth > 0 && availableHeight > 0 &&
            (configuredWidth != availableWidth || configuredHeight != availableHeight)
        ) {
            configuredWidth = availableWidth
            configuredHeight = availableHeight
            // Child layout parameters must be ready before FrameLayout measures them.
            configureTextSizes(availableWidth, availableHeight)
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun setFixedTextSize(view: AppCompatTextView, sizeSp: Float) {
        TextViewCompat.setAutoSizeTextTypeWithDefaults(
            view,
            TextViewCompat.AUTO_SIZE_TEXT_TYPE_NONE,
        )
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        attached = true
        ThemeBus.addListener(themeListener)
        refreshThemeChrome()
        clockTick.run()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        windowVisible = visibility == VISIBLE
        if (visibility == VISIBLE) {
            clockTick.run()
            syncAmbientTicker()
        } else {
            handler.removeCallbacks(clockTick)
            stopAmbientTicker()
        }
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacks(clockTick)
        attached = false
        windowVisible = false
        stopAmbientTicker()
        handler.removeCallbacks(themeChangeTick)
        ThemeBus.removeListener(themeListener)
        super.onDetachedFromWindow()
    }

    private companion object {
        /** Glow tick at motionScale 1; organic themes tick slower, sport is not animated at all. */
        const val AMBIENT_TICK_MS = 250f
        const val MIN_AMBIENT_TICK_MS = 80L
        const val MAX_AMBIENT_TICK_MS = 1500L

        const val PILL_BORDER_ALPHA = 0.25f
        const val PILL_PADDING_H_DP = 16f
        const val PILL_PADDING_V_DP = 12f
        const val PILL_MIN_WIDTH_DP = 160f
        const val PILL_SIDE_MARGIN_DP = 8f
        const val PILL_TOP_SHARE = 0.04f
        const val PILL_TOP_MIN_DP = 16f
    }
}
