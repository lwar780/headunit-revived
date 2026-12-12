package com.andrerinas.openheadunit.obd.drive

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Pure state-machine tests for [DrivePolicy] - no Android, synthetic timestamps only.
 * Thresholds come from the companion so the test tracks tuning changes automatically.
 */
class DrivePolicyTest {

    @Test
    fun startsParked() {
        assertEquals(DriveState.PARKED, DrivePolicy().state)
    }

    @Test
    fun highSpeedMovesImmediately() {
        val policy = DrivePolicy()
        val state = policy.feedSpeed(42.0, 0L)
        assertEquals(DriveState.MOVING, state)
    }

    @Test
    fun lowSpeedNeedsFullDwellBeforeParked() {
        val policy = DrivePolicy()
        policy.feedSpeed(42.0, 0L) // moving first
        val beforeDwell = policy.feedSpeed(0.5, DrivePolicy.PARKED_DWELL_MS - 1)
        assertEquals(DriveState.MOVING, beforeDwell)
        // Dwell accumulates from the first low-speed sample (t=9999); PARKED lands a full dwell later.
        val afterDwell = policy.feedSpeed(0.5, DrivePolicy.PARKED_DWELL_MS * 2)
        assertEquals(DriveState.PARKED, afterDwell)
    }

    @Test
    fun hysteresisBandHoldsState() {
        val policy = DrivePolicy()
        policy.feedSpeed(42.0, 0L)
        // 2 km/h sits between the thresholds: must not flip either way, even past the dwell.
        val held = policy.feedSpeed(2.0, DrivePolicy.PARKED_DWELL_MS * 5)
        assertEquals(DriveState.MOVING, held)
    }

    @Test
    fun nullSpeedFallsBackToAccelerometer() {
        val policy = DrivePolicy()
        policy.feedSpeed(42.0, 0L)
        policy.feedSpeed(null, 1_000L) // dropout, no recent samples -> hold MOVING
        assertEquals(DriveState.MOVING, policy.state)

        // Vibrating samples push back to MOVING; quiet samples plus dwell settle PARKED.
        val loud = 1.0 // well above ACCEL_MOTION_RMS_THRESHOLD
        val quiet = 0.01
        policy.feedAccelerometer(loud, 2_000L)
        assertEquals(DriveState.MOVING, policy.state)
        // Once the loud sample ages out of the window, the quiet feed starts the dwell.
        policy.feedAccelerometer(quiet, 6_000L)
        assertEquals(DriveState.MOVING, policy.state) // dwell just started
        policy.feedAccelerometer(quiet, 6_000L + DrivePolicy.PARKED_DWELL_MS)
        assertEquals(DriveState.PARKED, policy.state)
    }

    @Test
    fun accelerometerIgnoredWhileObdSpeedAvailable() {
        val policy = DrivePolicy()
        policy.feedSpeed(42.0, 0L)
        // Loud vibration must NOT flip a live-OBD MOVING verdict.
        policy.feedAccelerometer(2.0, 500L)
        assertEquals(DriveState.MOVING, policy.state)
    }

    @Test
    fun staleAccelWindowIsDropped() {
        val policy = DrivePolicy()
        policy.feedAccelerometer(1.0, 0L) // loud but alone
        // Feed a quiet sample far beyond the window: old loud sample evicted, quiet-only RMS
        // is below threshold, dwell from first sample has elapsed -> PARKED.
        val held = policy.feedAccelerometer(0.0, DrivePolicy.ACCEL_WINDOW_MS + 1_000L)
        assertEquals(DriveState.MOVING, held) // loud sample evicted; dwell just started
        val state = policy.feedAccelerometer(0.0, DrivePolicy.ACCEL_WINDOW_MS + 1_000L + DrivePolicy.PARKED_DWELL_MS)
        assertEquals(DriveState.PARKED, state)
    }
}