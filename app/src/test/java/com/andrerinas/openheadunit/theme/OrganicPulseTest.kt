package com.andrerinas.openheadunit.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import android.app.Application
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class OrganicPulseTest {

    @Test
    fun cycleIsFourMinutes() {
        assertEquals(240_000L, OrganicPulse.CYCLE_MS)
    }

    @Test
    fun hueOffsetStaysInRangeOverAWholeCycle() {
        var t = 0L
        while (t < OrganicPulse.CYCLE_MS) {
            val offset = OrganicPulse.hueOffset(t)
            assertTrue("hueOffset($t) = $offset below 0", offset >= 0f)
            assertTrue("hueOffset($t) = $offset at or above 360", offset < 360f)
            t += 7_777L
        }
    }

    @Test
    fun hueOffsetAtStartAndQuarterCycle() {
        assertEquals(0f, OrganicPulse.hueOffset(0L), 0.0001f)
        assertEquals(90f, OrganicPulse.hueOffset(OrganicPulse.CYCLE_MS / 4), 0.0001f)
        assertEquals(180f, OrganicPulse.hueOffset(OrganicPulse.CYCLE_MS / 2), 0.0001f)
    }

    @Test
    fun hueOffsetRepeatsEveryCycle() {
        val sample = 12_345L
        assertEquals(
            OrganicPulse.hueOffset(sample),
            OrganicPulse.hueOffset(sample + OrganicPulse.CYCLE_MS),
            0.0001f
        )
        assertEquals(
            OrganicPulse.hueOffset(sample),
            OrganicPulse.hueOffset(sample + 3 * OrganicPulse.CYCLE_MS),
            0.0001f
        )
    }

    @Test
    fun intensityStaysInUnitRange() {
        var t = 0L
        while (t < OrganicPulse.CYCLE_MS) {
            val intensity = OrganicPulse.intensity(t)
            assertTrue("intensity($t) = $intensity below 0", intensity >= 0f)
            assertTrue("intensity($t) = $intensity above 1", intensity <= 1f)
            t += 5_123L
        }
    }

    @Test
    fun intensityPeaksAtQuarterCycle() {
        val peak = OrganicPulse.intensity(OrganicPulse.CYCLE_MS / 4)
        assertEquals(1f, peak, 0.0001f)

        var t = 0L
        while (t < OrganicPulse.CYCLE_MS) {
            assertTrue(
                "intensity($t) = ${OrganicPulse.intensity(t)} exceeds peak $peak",
                OrganicPulse.intensity(t) <= peak + 0.0001f
            )
            t += 1_000L
        }
    }

    @Test
    fun intensityTroughsAtThreeQuarterCycle() {
        assertEquals(0f, OrganicPulse.intensity(3 * OrganicPulse.CYCLE_MS / 4), 0.0001f)
    }
}
