package com.andrerinas.openheadunit.obd.drive

import kotlin.math.sqrt

/**
 * Pure, Android-free state machine fusing OBD speed with accelerometer vibration into a
 * [DriveState] with hysteresis. No I/O, no clocks of its own — every call carries the
 * caller's [timestampMs] (monotonic, e.g. `SystemClock.elapsedRealtime()`), so tests drive
 * it with synthetic streams and production drives it from sensor/OBD callbacks.
 *
 * Precedence: while OBD speed is available it is authoritative (wheel-counted speed beats a
 * phone lying on the dashboard). A null speed — adapter absent, ignition-off session,
 * mid-drive dropout — falls back to the accelerometer window only.
 *
 * Not thread-safe: callers that feed from multiple threads must serialize (see
 * [DriveFusionDetector], which holds a lock around every feed).
 */
class DrivePolicy {

    /** Current fused state; PARKED until evidence says otherwise. */
    val state: DriveState
        get() = current

    private var current = DriveState.PARKED

    /** Start of the running "definitely stationary" dwell; null while not accumulating. */
    private var stationarySince: Long? = null

    /** True while the last [feedSpeed] carried a speed; false once OBD drops out. */
    private var obdAvailable = false

    /** Recent accelerometer magnitudes (gravity removed) paired with their timestamps. */
    private val accelWindow = ArrayDeque<AccelSample>()

    /**
     * Feeds the latest OBD speed in km/h, or null when no speed is available (dropout,
     * disconnected, PID absent). Returns the state after the update.
     */
    fun feedSpeed(kmh: Double?, timestampMs: Long): DriveState {
        if (kmh == null) {
            obdAvailable = false
            return evaluateAccelerometer(timestampMs)
        }
        obdAvailable = true
        if (kmh >= MOVING_ENTER_SPEED_KMH) {
            current = DriveState.MOVING
            stationarySince = null
        } else if (kmh < PARKED_CONFIRM_SPEED_KMH) {
            val since = stationarySince ?: timestampMs.also { stationarySince = it }
            if (timestampMs - since >= PARKED_DWELL_MS) current = DriveState.PARKED
        }
        // Between the two thresholds: the hysteresis band — hold whatever state we had.
        return current
    }

    /**
     * Feeds one accelerometer sample: gravity removed magnitude in m/s^2 at [timestampMs].
     * Only re-evaluates the state when OBD speed is unavailable; otherwise it just keeps
     * the window fresh so a dropout has recent data to fall back on.
     */
    fun feedAccelerometer(gravityRemovedMagnitude: Double, timestampMs: Long): DriveState {
        val magnitude = if (gravityRemovedMagnitude.isFinite() && gravityRemovedMagnitude > 0) {
            gravityRemovedMagnitude
        } else {
            0.0
        }
        accelWindow.addLast(AccelSample(magnitude, timestampMs))
        while (accelWindow.isNotEmpty() && timestampMs - accelWindow.first().timestampMs > ACCEL_WINDOW_MS) {
            accelWindow.removeFirst()
        }
        if (obdAvailable) return current
        return evaluateAccelerometer(timestampMs)
    }

    /** Accelerometer-only decision: vibration RMS above the motion floor says MOVING at once;
     * below it, PARKED only after the dwell has elapsed. No recent samples => hold. */
    private fun evaluateAccelerometer(timestampMs: Long): DriveState {
        val rms = windowRms(timestampMs) ?: return current
        if (rms >= ACCEL_MOTION_RMS_THRESHOLD) {
            current = DriveState.MOVING
            stationarySince = null
        } else {
            val since = stationarySince ?: timestampMs.also { stationarySince = it }
            if (timestampMs - since >= PARKED_DWELL_MS) current = DriveState.PARKED
        }
        return current
    }

    /** RMS of the magnitudes inside the window, or null when the window holds nothing recent. */
    private fun windowRms(timestampMs: Long): Double? {
        if (accelWindow.isEmpty()) return null
        var sum = 0.0
        for (sample in accelWindow) {
            sum += sample.magnitude * sample.magnitude
        }
        return sqrt(sum / accelWindow.size)
    }

    private class AccelSample(val magnitude: Double, val timestampMs: Long)

    companion object {
        /**
         * Speed at or above which the vehicle counts as MOVING, km/h. 3 km/h is a brisk walk
         * / slow jog — well above anything a parked car's wheel sensor or ECU rounding can
         * emit, and below stop-and-go crawl, so creeping traffic never reads as PARKED.
         */
        const val MOVING_ENTER_SPEED_KMH = 3.0

        /**
         * Speed below which the vehicle counts as stationary, km/h. 1.5 km/h is slower than
         * walking pace and below typical idle-creep of an automatic transmission; the band
         * [1.5, 3) is the hysteresis gap that stops the state flapping on noisy low speeds.
         */
        const val PARKED_CONFIRM_SPEED_KMH = 1.5

        /**
         * How long the low-speed (or low-vibration) evidence must persist before declaring
         * PARKED, milliseconds. 10 s covers brief stops that are not a park — pull-overs,
         * short light cycles' creep — while keeping the parked pill responsive for real stops.
         */
        const val PARKED_DWELL_MS = 10_000L

        /**
         * Accelerometer RMS (gravity removed, m/s^2) above which the device counts as moving.
         * Engine idling through the mount and phone-on-dash noise sits under ~0.1 m/s^2; any
         * real road surface transmits at least ~0.3 m/s^2 of suspension/tyre vibration. 0.30
         * m/s^2 is the GPS-free noise floor: below it the car is still, above it it is moving.
         */
        const val ACCEL_MOTION_RMS_THRESHOLD = 0.30

        /** Span of accelerometer samples folded into the RMS, milliseconds. 3 s smooths out
         * single-bump spikes and single-sample stalls without lagging real transitions. */
        const val ACCEL_WINDOW_MS = 3_000L
    }
}