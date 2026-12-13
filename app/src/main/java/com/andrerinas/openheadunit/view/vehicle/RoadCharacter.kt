package com.andrerinas.openheadunit.view.vehicle

import kotlin.math.absoluteValue

/**
 * Broad road classification used by glyph renderers to decide visual styling.
 * Pure Kotlin: no Android dependencies, fully unit-testable.
 */
enum class RoadClass {
    CITY,
    SUBURBAN,
    HIGHWAY,
    RURAL,
}

/**
 * Derived road character for a point in time: how many lanes, how curvy,
 * how dense the lane markings are, and how wide the shoulder is.
 *
 * Values are normalized so renderers can map them directly:
 *  - curveAmplitude: 0..1 (straight .. very curvy)
 *  - dashDensity:    0..1 (sparse .. dense lane markings)
 *  - shoulderWidth:  0..1 (no shoulder .. wide shoulder)
 */
data class RoadCharacter(
    val roadClass: RoadClass,
    val laneCount: Int,
    val curveAmplitude: Float,
    val dashDensity: Float,
    val shoulderWidth: Float,
) {
    init {
        require(laneCount >= 1) { "laneCount must be >= 1, got $laneCount" }
        require(curveAmplitude in 0f..1f) { "curveAmplitude must be in 0..1, got $curveAmplitude" }
        require(dashDensity in 0f..1f) { "dashDensity must be in 0..1, got $dashDensity" }
        require(shoulderWidth in 0f..1f) { "shoulderWidth must be in 0..1, got $shoulderWidth" }
    }

    companion object {
        /**
         * Derive road character from speed + curvature.
         *
         * @param speedKmh null when the vehicle is parked/static.
         * @param curvature signed curvature value; magnitude drives curveAmplitude.
         * @param moving true when the vehicle is in motion (used only as a hint
         *        for parked cases; PARKED always yields static CITY).
         */
        fun from(speedKmh: Float?, curvature: Float, moving: Boolean): RoadCharacter {
            val roadClass = when {
                speedKmh == null -> RoadClass.CITY // parked: static city block
                speedKmh < 40f -> RoadClass.CITY
                speedKmh < 70f -> RoadClass.SUBURBAN
                else -> RoadClass.HIGHWAY
            }

            val laneCount = when (roadClass) {
                RoadClass.CITY -> 1
                RoadClass.SUBURBAN -> 2
                RoadClass.HIGHWAY -> 3
                RoadClass.RURAL -> 1
            }

            // Curve amplitude scales with |curvature|, clamped into 0..1.
            val curveAmplitude = curvature.coerceIn(-1f, 1f).absoluteValue

            val dashDensity = when (roadClass) {
                RoadClass.CITY -> 0.2f
                RoadClass.SUBURBAN -> 0.5f
                RoadClass.HIGHWAY -> 0.8f
                RoadClass.RURAL -> 0.3f
            }

            val shoulderWidth = when (roadClass) {
                RoadClass.CITY -> 0.05f
                RoadClass.SUBURBAN -> 0.25f
                RoadClass.HIGHWAY -> 0.45f
                RoadClass.RURAL -> 0.15f
            }

            return RoadCharacter(
                roadClass = roadClass,
                laneCount = laneCount,
                curveAmplitude = curveAmplitude,
                dashDensity = dashDensity,
                shoulderWidth = shoulderWidth,
            )
        }
    }
}