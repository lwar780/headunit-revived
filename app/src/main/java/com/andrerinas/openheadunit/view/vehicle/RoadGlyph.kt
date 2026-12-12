package com.andrerinas.openheadunit.view.vehicle

/**
 * Realtime road glyph, generated in code: a perspective road strip the [VehicleGlyphView]
 * redraws from live drive data. No assets, no library.
 *
 * Geometry (canonical 100 x 200 box, y down):
 * - The road is a trapezoid: narrow at the horizon (top), wide at the viewer (bottom).
 * - [curvature] (-1..1) slides the horizon point left/right and bends the edges, giving a
 *   cheap but honest "turning" read from steering/gyro without any map data.
 * - The centerline is a dashed segment whose dash offset scrolls with [scroll] (fed from
 *   speed), so motion reads even when the car graphic is static.
 *
 * Pure math on primitives; the caller supplies colors and the scroll value.
 */
object RoadGlyph {

    const val BASE_W = 100f
    const val BASE_H = 200f

    /** Road half-width at the bottom edge and at the horizon. */
    private const val BOTTOM_HALF = 42f
    const val HORIZON_HALF = 10f
    const val HORIZON_Y = 30f
    private const val DASH = 14f
    private const val GAP = 10f

    /**
     * Anchor points for the road polygon and centerline: horizon center x, mid center x, and
     * the bottom half-width. The view draws the road as two edge polylines through these.
     */
    fun anchors(curvature: Float): Triple<Float, Float, Float> {
        val c = curvature.coerceIn(-1f, 1f)
        return Triple(BASE_W / 2f + c * 18f, BASE_W / 2f + c * 8f, BOTTOM_HALF)
    }


    /**
     * Centerline dash segments as (yStart, yEnd) pairs covering the box, phase-shifted by
     * [scroll] so they scroll with speed. Returns up to [maxDashes] segments, nearest first.
     */
    fun dashes(scroll: Float, maxDashes: Int = 6): List<FloatArray> {
        val period = DASH + GAP
        val phase = ((scroll % period) + period) % period
        val out = ArrayList<FloatArray>(maxDashes)
        var y = HORIZON_Y - phase
        var count = 0
        while (y < BASE_H && count < maxDashes) {
            val top = maxOf(y, HORIZON_Y)
            val bottom = minOf(y + DASH, BASE_H)
            if (bottom > top) out.add(floatArrayOf(top, bottom))
            y += period
            count++
        }
        return out
    }
}