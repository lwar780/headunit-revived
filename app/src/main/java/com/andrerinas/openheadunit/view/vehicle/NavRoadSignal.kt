package com.andrerinas.openheadunit.view.vehicle

import kotlin.math.abs

/**
 * Turns the phone's turn-by-turn data into the road the glyph draws. Pure Kotlin, no Android
 * types, so it is unit-testable on the JVM.
 *
 * - [urgency] ramps 0 -> 1 as the next turn gets closer (0.6 mi, the range the TrailCurrent
 *   HMI uses for its turn cue).
 * - [curvature] is the turn's sharpness scaled by urgency, so a bend only appears as it
 *   approaches. Unknown distance or direction means no bend, never a stale one.
 * - [laneCount] is the lane count the phone reports for the current step, clamped.
 */
object NavRoadSignal {
    const val URGENCY_RANGE_M = 966f
    const val FULL_TURN_DEG = 90f
    const val MAX_LANES = 4

    fun urgency(distanceMeters: Int?): Float {
        if (distanceMeters == null || distanceMeters < 0) return 0f
        return (1f - distanceMeters / URGENCY_RANGE_M).coerceIn(0f, 1f)
    }

    /** Signed -1 (left) .. +1 (right). [rightTurn] null = direction unknown, so no bend. */
    fun curvature(turnAngleDeg: Int?, rightTurn: Boolean?, urgency: Float): Float {
        if (turnAngleDeg == null || rightTurn == null || urgency <= 0f) return 0f
        val magnitude = (abs(turnAngleDeg) / FULL_TURN_DEG).coerceIn(0f, 1f) * urgency
        return if (rightTurn) magnitude else -magnitude
    }

    fun laneCount(lanes: Int?): Int? = lanes?.takeIf { it > 0 }?.coerceAtMost(MAX_LANES)
}
