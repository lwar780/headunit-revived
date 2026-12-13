package com.andrerinas.openheadunit.dashcam

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Sharp-jolt detector over accelerometer samples. Pure, so it is unit-tested on the JVM.
 *
 * Gravity is removed by comparing the vector length to 1 g, so holding the tablet at any angle
 * does not trip it; only a real jolt does. A debounce stops one impact counting several times.
 */
class BumpDetector(
    private val thresholdG: Float = DashcamPolicy.BUMP_THRESHOLD_G,
    private val debounceMs: Long = DashcamPolicy.BUMP_DEBOUNCE_MS,
) {
    private var lastBumpMs = Long.MIN_VALUE / 2

    /** Largest jolt seen since [reset]; handy for threshold tuning on a real drive. */
    var peakG: Float = 0f
        private set

    /** True once per jolt. */
    fun onSample(ax: Float, ay: Float, az: Float, nowMs: Long): Boolean {
        val magnitudeG = sqrt(ax * ax + ay * ay + az * az) / GRAVITY
        val joltG = abs(magnitudeG - 1f)
        if (joltG > peakG) peakG = joltG
        if (joltG < thresholdG) return false
        if (nowMs - lastBumpMs < debounceMs) return false
        lastBumpMs = nowMs
        return true
    }

    fun reset() {
        peakG = 0f
        lastBumpMs = Long.MIN_VALUE / 2
    }

    private companion object {
        const val GRAVITY = 9.80665f
    }
}
