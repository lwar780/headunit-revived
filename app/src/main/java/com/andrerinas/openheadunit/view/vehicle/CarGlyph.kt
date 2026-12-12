package com.andrerinas.openheadunit.view.vehicle

import kotlin.math.min

/**
 * Top-down car glyph, generated entirely in code - no image assets, no SVG library.
 *
 * One geometry, two outputs: [svg] emits a lightweight SVG string (export/preview) via plain
 * string building, while [bodyRect]/[wheelRects] expose the same numbers as [GlyphRect]s the
 * [VehicleGlyphView] draws on a Canvas, so screen and SVG never drift apart.
 *
 * Pure: deterministic math on primitives, no Android, unit-testable. Status colors come from
 * the caller (theme tokens, drive state).
 *
 * Canonical box: 100 x 200, origin top-left, y down. Body inset 14/6; wheels 10x30 poking 6
 * outside the body, top pair 34 below the body top, bottom pair mirrored from the bottom.
 */
object CarGlyph {

    const val BASE_W = 100f
    const val BASE_H = 200f

    private const val BODY_INSET_X = 14f
    private const val BODY_INSET_Y = 6f
    private const val BODY_CORNER = 26f
    private const val WHEEL_W = 10f
    private const val WHEEL_H = 30f
    private const val WHEEL_OUT = 6f
    private const val WHEEL_INSET_Y = 34f
    private const val HOOD_LINE_Y = 52f

    /** Body outline rect, scaled to [w]x[h]. */
    fun bodyRect(w: Float, h: Float): GlyphRect {
        val ix = w * BODY_INSET_X / BASE_W
        val iy = h * BODY_INSET_Y / BASE_H
        return GlyphRect(ix, iy, w - ix, h - iy)
    }

    /** Four wheel rects, scaled to [w]x[h]; they poke [WHEEL_OUT] outside the body sides. */
    fun wheelRects(w: Float, h: Float): List<GlyphRect> {
        val sx = w / BASE_W
        val sy = h / BASE_H
        val ww = WHEEL_W * sx
        val wh = WHEEL_H * sy
        val left = w * BODY_INSET_X / BASE_W - WHEEL_OUT * sx
        val right = w - w * BODY_INSET_X / BASE_W - WHEEL_W * sx + WHEEL_OUT * sx
        val top = h * BODY_INSET_Y / BASE_H + WHEEL_INSET_Y * sy
        val bottom = h - h * BODY_INSET_Y / BASE_H - WHEEL_INSET_Y * sy - wh
        return listOf(
            GlyphRect(left, top, left + ww, top + wh),
            GlyphRect(right, top, right + ww, top + wh),
            GlyphRect(left, bottom, left + ww, bottom + wh),
            GlyphRect(right, bottom, right + ww, bottom + wh),
        )
    }

    /** Hood crease y, scaled. */
    fun hoodLineY(h: Float): Float = h * HOOD_LINE_Y / BASE_H

    /** Body corner radius, scaled and capped so the body never becomes an ellipse. */
    fun cornerRadius(w: Float): Float = min(BODY_CORNER * w / BASE_W, w / 2f)

    /**
     * Lightweight SVG for the glyph: body, hood crease, four wheels, optional headlight dots.
     * [bodyColor]/[wheelColor] are "#RRGGBB"; [headlightsOn] adds two warm front dots.
     */
    fun svg(bodyColor: String, wheelColor: String, headlightsOn: Boolean): String {
        val w = BASE_W
        val h = BASE_H
        val bw = w - 2 * BODY_INSET_X
        val bh = h - 2 * BODY_INSET_Y
        val wheelYTop = BODY_INSET_Y + WHEEL_INSET_Y
        val wheelYBottom = h - BODY_INSET_Y - WHEEL_INSET_Y - WHEEL_H
        val leftX = BODY_INSET_X - WHEEL_OUT
        val rightX = w - BODY_INSET_X - WHEEL_W + WHEEL_OUT
        val headlights = if (headlightsOn) {
            "  <circle cx=\"${BODY_INSET_X + 14f}\" cy=\"${BODY_INSET_Y + 12f}\" r=\"5\" fill=\"#FFF7C4\"/>\n" +
                "  <circle cx=\"${w - BODY_INSET_X - 14f}\" cy=\"${BODY_INSET_Y + 12f}\" r=\"5\" fill=\"#FFF7C4\"/>\n"
        } else ""
        return buildString {
            append("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 $w $h\">\n")
            append("  <rect x=\"$BODY_INSET_X\" y=\"$BODY_INSET_Y\" width=\"$bw\" height=\"$bh\" rx=\"$BODY_CORNER\" fill=\"$bodyColor\"/>\n")
            append("  <line x1=\"${BODY_INSET_X + 8f}\" y1=\"$HOOD_LINE_Y\" x2=\"${w - BODY_INSET_X - 8f}\" y2=\"$HOOD_LINE_Y\" stroke=\"#000000\" stroke-opacity=\"0.2\" stroke-width=\"3\"/>\n")
            append(wheel(leftX, wheelYTop, wheelColor))
            append(wheel(rightX, wheelYTop, wheelColor))
            append(wheel(leftX, wheelYBottom, wheelColor))
            append(wheel(rightX, wheelYBottom, wheelColor))
            append(headlights)
            append("</svg>\n")
        }
    }

    private fun wheel(x: Float, y: Float, color: String): String =
        "  <rect x=\"$x\" y=\"$y\" width=\"$WHEEL_W\" height=\"$WHEEL_H\" rx=\"${WHEEL_W / 2f}\" fill=\"$color\"/>\n"
}

/** Plain rect so pure tests stay free of android.graphics.RectF. */
data class GlyphRect(val left: Float, val top: Float, val right: Float, val bottom: Float)