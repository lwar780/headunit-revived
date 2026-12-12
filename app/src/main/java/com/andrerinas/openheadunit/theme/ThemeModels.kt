package com.andrerinas.openheadunit.theme

/**
 * The theme-mode contract: shared models, the built-in palettes, pure color math and the
 * [ThemeBus] every themed surface reads from.
 *
 * Design sources (web inspiration, adapted):
 * - MIUI / HyperOS: large rounded "squircle" cards, control-center tiles, the "Super Island"
 *   floating pill for live status (nav turn, track, clock) over the Android Auto projection.
 * - Material 3 tonal palettes + dynamic color: one accent drives surface tints instead of
 *   hand-picked pairs.
 * - Pastel palettes: low-saturation warm paper backgrounds, lavender/mint/peach accents.
 * - Organic/live: a slow hue pulse over an earthy gradient (moss/teal/sand), driven by
 *   [OrganicPulse] so it stays pure-JVM and testable.
 * - Sporty: near-black base, blaze-orange accent, redline glow, faster motion.
 *
 * Hard rules for every file in this package and its slices:
 * - minSdk 16: NO ConcurrentLinkedDeque, CompletableFuture, String.join, Objects.requireNonNull,
 *   java.time, streams. Plain Kotlin + android.graphics.Color only.
 * - Pure math here; no Android lifecycle, no singletons holding Context beyond [ThemeBus] state.
 * - Changing a theme must be cheap: resolve tokens, notify listeners, let views restyle.
 */

/** Which look the whole experience wears. STOCK keeps the current (untouched) appearance. */
enum class ThemeId(val value: Int) {
    STOCK(0),
    PASTEL(1),
    ORGANIC(2),
    SPORT(3);

    companion object {
        private val map = values().associateBy(ThemeId::value)
        fun fromInt(value: Int): ThemeId? = map[value]
    }
}

/**
 * Everything a themed surface needs to paint itself. Colors are ARGB ints; radii are dp;
 * [motionScale] multiplies animation durations (0 = instant, 1 = designed pace).
 */
data class ThemeTokens(
    val background: Int,
    val surface: Int,
    val surfaceElevated: Int,
    val accent: Int,
    val accentSoft: Int,
    val onAccent: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val gradientStart: Int,
    val gradientEnd: Int,
    val glow: Int,
    val cornerRadiusDp: Float,
    val pillRadiusDp: Float,
    val motionScale: Float
)

/** A full theme: day + night token sets and what it is allowed to animate. */
data class ThemeSpec(
    val id: ThemeId,
    val displayName: String,
    val day: ThemeTokens,
    val night: ThemeTokens,
    /** True when a slow ambient hue pulse is welcome (organic themes). */
    val organic: Boolean,
    /** True when the ambient glow reacts to live state (speed/night) instead of only time. */
    val liveReactive: Boolean
)

/**
 * The built-in palettes. Owned by the contract so every slice renders the same colors and the
 * visual design cannot drift between slices. Hex values are deliberate: pastels stay below ~70%
 * saturation, sport stays above 90% contrast against its base.
 */
object BuiltInThemes {

    // ---- STOCK: mirrors the current look (deep neutral night / warm-paper day) ----
    private val STOCK = ThemeSpec(
        id = ThemeId.STOCK,
        displayName = "Stock",
        day = ThemeTokens(
            background = 0xFFF4F4F2.toInt(), surface = 0xFFFFFFFF.toInt(), surfaceElevated = 0xFFFAFAF8.toInt(),
            accent = 0xFF2F6FED.toInt(), accentSoft = 0xFFD8E4FB.toInt(), onAccent = 0xFFFFFFFF.toInt(),
            textPrimary = 0xFF14161A.toInt(), textSecondary = 0xFF5C6270.toInt(),
            gradientStart = 0xFFE8EEF9.toInt(), gradientEnd = 0xFFF4F4F2.toInt(), glow = 0xFF2F6FED.toInt(),
            cornerRadiusDp = 12f, pillRadiusDp = 20f, motionScale = 1.0f
        ),
        night = ThemeTokens(
            background = 0xFF101214.toInt(), surface = 0xFF1A1D21.toInt(), surfaceElevated = 0xFF22262B.toInt(),
            accent = 0xFF6EA3FF.toInt(), accentSoft = 0xFF22304A.toInt(), onAccent = 0xFF0B1220.toInt(),
            textPrimary = 0xFFECEFF4.toInt(), textSecondary = 0xFF9AA3AF.toInt(),
            gradientStart = 0xFF161A20.toInt(), gradientEnd = 0xFF101214.toInt(), glow = 0xFF6EA3FF.toInt(),
            cornerRadiusDp = 12f, pillRadiusDp = 20f, motionScale = 1.0f
        ),
        organic = false, liveReactive = false
    )

    // ---- PASTEL: warm paper, lavender/mint/peach accents, soft and calm ----
    private val PASTEL = ThemeSpec(
        id = ThemeId.PASTEL,
        displayName = "Pastel",
        day = ThemeTokens(
            background = 0xFFFDF6EF.toInt(), surface = 0xFFFFFDF9.toInt(), surfaceElevated = 0xFFF7EDE4.toInt(),
            accent = 0xFF8FA8E0.toInt(), accentSoft = 0xFFE9E2F6.toInt(), onAccent = 0xFF2B2A33.toInt(),
            textPrimary = 0xFF3B3743.toInt(), textSecondary = 0xFF7A7386.toInt(),
            gradientStart = 0xFFFDE2E4.toInt(), gradientEnd = 0xFFE4EDE6.toInt(), glow = 0xFFEFC3CB.toInt(),
            cornerRadiusDp = 22f, pillRadiusDp = 30f, motionScale = 1.15f
        ),
        night = ThemeTokens(
            background = 0xFF2A2436.toInt(), surface = 0xFF352E45.toInt(), surfaceElevated = 0xFF3E3652.toInt(),
            accent = 0xFFC7B6E8.toInt(), accentSoft = 0xFF453A5C.toInt(), onAccent = 0xFF241F30.toInt(),
            textPrimary = 0xFFEFEAF7.toInt(), textSecondary = 0xFFB1A8C2.toInt(),
            gradientStart = 0xFF332B44.toInt(), gradientEnd = 0xFF262033.toInt(), glow = 0xFFC7B6E8.toInt(),
            cornerRadiusDp = 22f, pillRadiusDp = 30f, motionScale = 1.15f
        ),
        organic = true, liveReactive = false
    )

    // ---- ORGANIC: live earthy gradient (moss/teal/sand) with a slow hue pulse ----
    private val ORGANIC = ThemeSpec(
        id = ThemeId.ORGANIC,
        displayName = "Organic",
        day = ThemeTokens(
            background = 0xFFF6F4EC.toInt(), surface = 0xFFFCFBF5.toInt(), surfaceElevated = 0xFFEDEBDF.toInt(),
            accent = 0xFF5E9E7E.toInt(), accentSoft = 0xFFDCE9DF.toInt(), onAccent = 0xFF142A1E.toInt(),
            textPrimary = 0xFF2C3329.toInt(), textSecondary = 0xFF66705F.toInt(),
            gradientStart = 0xFF8FBF9F.toInt(), gradientEnd = 0xFFE9D8A6.toInt(), glow = 0xFF5FB3A1.toInt(),
            cornerRadiusDp = 24f, pillRadiusDp = 32f, motionScale = 1.3f
        ),
        night = ThemeTokens(
            background = 0xFF1B2420.toInt(), surface = 0xFF24302A.toInt(), surfaceElevated = 0xFF2C3B33.toInt(),
            accent = 0xFF7FC79F.toInt(), accentSoft = 0xFF2E4438.toInt(), onAccent = 0xFF0F1D16.toInt(),
            textPrimary = 0xFFE7EFE6.toInt(), textSecondary = 0xFF9DB0A0.toInt(),
            gradientStart = 0xFF2C4438.toInt(), gradientEnd = 0xFF1B2420.toInt(), glow = 0xFF5FB3A1.toInt(),
            cornerRadiusDp = 24f, pillRadiusDp = 32f, motionScale = 1.3f
        ),
        organic = true, liveReactive = true
    )

    // ---- SPORT: near-black base, blaze-orange accent, redline glow, fast motion ----
    private val SPORT = ThemeSpec(
        id = ThemeId.SPORT,
        displayName = "Sport",
        day = ThemeTokens(
            background = 0xFFF2F2F4.toInt(), surface = 0xFFFFFFFF.toInt(), surfaceElevated = 0xFFE9EAEE.toInt(),
            accent = 0xFFE8431F.toInt(), accentSoft = 0xFFFBE9E2.toInt(), onAccent = 0xFFFFFFFF.toInt(),
            textPrimary = 0xFF17181C.toInt(), textSecondary = 0xFF5A5E68.toInt(),
            gradientStart = 0xFF26292F.toInt(), gradientEnd = 0xFF17181C.toInt(), glow = 0xFFFF6A3D.toInt(),
            cornerRadiusDp = 14f, pillRadiusDp = 22f, motionScale = 0.8f
        ),
        night = ThemeTokens(
            background = 0xFF0C0E12.toInt(), surface = 0xFF161A20.toInt(), surfaceElevated = 0xFF1F242C.toInt(),
            accent = 0xFFFF5A36.toInt(), accentSoft = 0xFF3A2018.toInt(), onAccent = 0xFF140803.toInt(),
            textPrimary = 0xFFF4F5F7.toInt(), textSecondary = 0xFF8E95A1.toInt(),
            gradientStart = 0xFF1A1D24.toInt(), gradientEnd = 0xFF0C0E12.toInt(), glow = 0xFFFF5A36.toInt(),
            cornerRadiusDp = 14f, pillRadiusDp = 22f, motionScale = 0.8f
        ),
        organic = false, liveReactive = true
    )

    val ALL: List<ThemeSpec> = listOf(STOCK, PASTEL, ORGANIC, SPORT)

    fun byId(id: ThemeId): ThemeSpec = ALL.first { it.id == id }
}

/**
 * Pure, API-16-safe color math. Shifts a color's hue in HSV space and recombines with the
 * original saturation/value so pastels stay pastel and neons stay neon.
 */
object ThemeColorMath {

    /** hueShiftDegrees in [-180, 180]; 0 returns the input unchanged. */
    fun hueShift(color: Int, hueShiftDegrees: Int): Int {
        if (hueShiftDegrees == 0) return color
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(color, hsv)
        hsv[0] = (hsv[0] + hueShiftDegrees).mod(360f)
        return android.graphics.Color.HSVToColor(hsv)
    }

    /** Blends two ARGB colors; t=0 -> a, t=1 -> b. Alpha is taken from b. */
    fun blend(a: Int, b: Int, t: Float): Int {
        val c = t.coerceIn(0f, 1f)
        return android.graphics.Color.argb(
            Math.round(android.graphics.Color.alpha(b) * c + android.graphics.Color.alpha(a) * (1 - c)),
            Math.round(android.graphics.Color.red(b) * c + android.graphics.Color.red(a) * (1 - c)),
            Math.round(android.graphics.Color.green(b) * c + android.graphics.Color.green(a) * (1 - c)),
            Math.round(android.graphics.Color.blue(b) * c + android.graphics.Color.blue(a) * (1 - c))
        )
    }
}

/**
 * The slow ambient pulse for organic themes. Pure function of elapsed wall time so it is
 * unit-testable and identical on every surface: one full hue cycle every ~4 minutes.
 *
 * @return hue offset in degrees, in [0, 360).
 */
object OrganicPulse {

    const val CYCLE_MS: Long = 4 * 60 * 1000L

    fun hueOffset(elapsedMs: Long): Float {
        val phase = (elapsedMs % CYCLE_MS).toFloat() / CYCLE_MS
        return phase * 360f
    }

    /** How strongly the pulse should tint a glow: 0..1, gentle sine so it never strobes. */
    fun intensity(elapsedMs: Long): Float {
        val phase = (elapsedMs % CYCLE_MS).toFloat() / CYCLE_MS
        return 0.5f + 0.5f * kotlin.math.sin(phase * 2.0 * kotlin.math.PI).toFloat()
    }
}

/**
 * Persistence contract for theme choices. Implemented over Settings (key `theme-id`,
 * `theme-accent-hue`, `theme-auto-switch`, `theme-live-ambient`) by the ThemeKit slice.
 * Listener fires whenever any value changes, from any thread; [ThemeBus] funnels it to the UI.
 */
interface ThemeStore {
    fun themeId(): ThemeId
    fun setThemeId(id: ThemeId)
    /** User accent knob in degrees, [-180, 180]. 0 keeps palette-true accents. */
    fun accentHueShift(): Int
    fun setAccentHueShift(degrees: Int)
    /** Follow the app's night detection (light sensor / sunrise) for day-vs-night tokens. */
    fun autoSwitch(): Boolean
    fun setAutoSwitch(enabled: Boolean)
    /** Ambient glow animates (organic pulse / live reactivity) when true. */
    fun liveAmbient(): Boolean
    fun setLiveAmbient(enabled: Boolean)
    /** While the vehicle MOVES and this is true, tokens force the night palette (less glare). */
    fun driveAutoTheme(): Boolean
    fun setDriveAutoTheme(enabled: Boolean)
    fun addListener(listener: () -> Unit)
    fun removeListener(listener: () -> Unit)
}

/**
 * The hub every themed surface reads from. App startup calls [init] once and
 * [updateNight] whenever the day/night state changes; UI slices subscribe with
 * [addListener] and repaint on every [tokens] change.
 *
 * Thread rule: [init]/[updateNight] are called from the main thread at startup and from
 * AppThemeManager's callbacks; listeners must be cheap and thread-safe to add/remove.
 */
object ThemeBus {

    private var store: ThemeStore? = null
    private var nightActive: Boolean = false
    private val listeners = mutableListOf<(ThemeTokens) -> Unit>()

    fun init(store: ThemeStore) {
        this.store = store
        store.addListener { notifyListeners() }
        notifyListeners()
    }

    /** Called when the app's night state changes (AppThemeManager / integration point). */
    fun updateNight(isNight: Boolean) {
        if (nightActive != isNight) {
            nightActive = isNight
            notifyListeners()
        }
    }

    /** True while the fused drive state says MOVING (DriveStateHub bridge at startup). */
    @Volatile
    private var driveMoving: Boolean = false

    /** Called from the DriveStateHub listener installed at [init]-time wiring. */
    fun updateDriveMoving(moving: Boolean) {
        if (driveMoving != moving) {
            driveMoving = moving
            notifyListeners()
        }
    }

    fun isInitialized(): Boolean = store != null

    fun themeId(): ThemeId = store?.themeId() ?: ThemeId.STOCK

    fun tokens(): ThemeTokens {
        val s = store ?: return BuiltInThemes.byId(ThemeId.STOCK).day
        val spec = BuiltInThemes.byId(s.themeId())
        val driveDark = s.driveAutoTheme() && driveMoving
        val base = if (s.autoSwitch() && (nightActive || driveDark)) spec.night else spec.day
        return applyAccentShift(base, s.accentHueShift())
    }

    /** Applies the user's hue knob to accent, accentSoft and glow. Pure; also used by tests. */
    fun applyAccentShift(base: ThemeTokens, hueShiftDegrees: Int): ThemeTokens {
        if (hueShiftDegrees == 0) return base
        return base.copy(
            accent = ThemeColorMath.hueShift(base.accent, hueShiftDegrees),
            accentSoft = ThemeColorMath.hueShift(base.accentSoft, hueShiftDegrees),
            glow = ThemeColorMath.hueShift(base.glow, hueShiftDegrees)
        )
    }

    fun addListener(listener: (ThemeTokens) -> Unit) {
        synchronized(listeners) { listeners.add(listener) }
    }

    fun removeListener(listener: (ThemeTokens) -> Unit) {
        synchronized(listeners) { listeners.remove(listener) }
    }

    private fun notifyListeners() {
        val snapshot = synchronized(listeners) { listeners.toList() }
        val tokens = tokens()
        for (listener in snapshot) {
            listener(tokens)
        }
    }
}