package com.andrerinas.openheadunit.view

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import com.andrerinas.openheadunit.theme.ThemeColorMath
import com.andrerinas.openheadunit.theme.ThemeTokens

/**
 * The themed "ambient edge glow": a low-alpha rounded frame just inside the projection chrome,
 * drawn in [ThemeTokens.glow]. Two passes, a wide soft halo and a thin brighter core, so the
 * frame reads as light bleeding in from the screen edge rather than as a hard border.
 *
 * Pure drawing only: the caller owns the [Paint], the [RectF] scratch bounds and the pulse
 * value, so an animation tick allocates nothing. [pulse] is 0..1 from `OrganicPulse.intensity`
 * (or [IDLE_PULSE] when the pulse is off), and it scales the alpha, never the geometry.
 *
 * Used only by themed surfaces: STOCK never calls it, so the stock overlay is untouched.
 */
object ThemeAmbientFrame {

    /** Pulse value for a steady, unanimated glow: the middle of the designed low-alpha range. */
    const val IDLE_PULSE: Float = 0.35f

    private const val INSET_DP = 6f
    private const val HALO_STROKE_DP = 8f
    private const val CORE_STROKE_DP = 1.5f

    // Alpha stays low on purpose: the frame sits over live navigation, it must never compete.
    private const val HALO_BASE_ALPHA = 0.04f
    private const val HALO_PULSE_ALPHA = 0.08f
    private const val CORE_BASE_ALPHA = 0.16f
    private const val CORE_PULSE_ALPHA = 0.26f

    /** [color]'s RGB with its alpha scaled to [fraction] (0..1), so low alpha keeps the hue true. */
    fun withAlpha(color: Int, fraction: Float): Int =
        ThemeColorMath.blend(color and 0x00FFFFFF, color, fraction.coerceIn(0f, 1f))

    /** Soft halo color, [ThemeTokens.glow] at 4..12 % alpha. */
    fun haloColor(tokens: ThemeTokens, pulse: Float): Int =
        withAlpha(tokens.glow, HALO_BASE_ALPHA + HALO_PULSE_ALPHA * pulse.coerceIn(0f, 1f))

    /** Core line color, [ThemeTokens.glow] at 16..42 % alpha. */
    fun coreColor(tokens: ThemeTokens, pulse: Float): Int =
        withAlpha(tokens.glow, CORE_BASE_ALPHA + CORE_PULSE_ALPHA * pulse.coerceIn(0f, 1f))

    /** Radius of the frame corners in px: the theme's pill radius, in px from [density]. */
    fun radiusPx(tokens: ThemeTokens, density: Float): Float = tokens.pillRadiusDp * density

    /**
     * Draws the frame into [canvas] using [bounds] as scratch space (no allocation per frame).
     * [density] is the display density, [pulse] the 0..1 intensity.
     */
    fun draw(
        canvas: Canvas,
        tokens: ThemeTokens,
        density: Float,
        pulse: Float,
        paint: Paint,
        bounds: RectF
    ) {
        val coreStroke = CORE_STROKE_DP * density
        val inset = INSET_DP * density + coreStroke / 2f
        val right = canvas.width - inset
        val bottom = canvas.height - inset
        if (right <= inset || bottom <= inset) return
        bounds.set(inset, inset, right, bottom)
        val radius = radiusPx(tokens, density)

        paint.isAntiAlias = true
        paint.style = Paint.Style.STROKE

        paint.strokeWidth = HALO_STROKE_DP * density
        paint.color = haloColor(tokens, pulse)
        canvas.drawRoundRect(bounds, radius, radius, paint)

        paint.strokeWidth = coreStroke
        paint.color = coreColor(tokens, pulse)
        canvas.drawRoundRect(bounds, radius, radius, paint)
    }
}
