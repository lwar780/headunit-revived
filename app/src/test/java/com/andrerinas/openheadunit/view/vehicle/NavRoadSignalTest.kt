package com.andrerinas.openheadunit.view.vehicle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavRoadSignalTest {

    @Test
    fun urgencyIsZeroWithoutADistanceOrWhenNegative() {
        assertEquals(0f, NavRoadSignal.urgency(null), 0f)
        assertEquals(0f, NavRoadSignal.urgency(-5), 0f)
    }

    @Test
    fun urgencyIsZeroBeyondTheRangeAndFullAtTheTurn() {
        assertEquals(0f, NavRoadSignal.urgency(5_000), 0f)
        assertEquals(1f, NavRoadSignal.urgency(0), 0f)
    }

    @Test
    fun urgencyRampsLinearlyAndNeverDecreases() {
        assertEquals(0.5f, NavRoadSignal.urgency(483), 0.01f)
        var previous = -1f
        for (metres in 1_000 downTo 0 step 50) {
            val value = NavRoadSignal.urgency(metres)
            assertTrue("urgency must rise as the turn nears", value >= previous)
            previous = value
        }
    }

    @Test
    fun curvatureNeedsAnAngleAndADirection() {
        assertEquals(0f, NavRoadSignal.curvature(null, true, 1f), 0f)
        assertEquals(0f, NavRoadSignal.curvature(90, null, 1f), 0f)
    }

    @Test
    fun curvatureIsZeroWhenTheTurnIsFarAway() {
        assertEquals(0f, NavRoadSignal.curvature(90, true, 0f), 0f)
    }

    @Test
    fun curvatureSignFollowsTheDirection() {
        assertTrue(NavRoadSignal.curvature(45, true, 1f) > 0f)
        assertTrue(NavRoadSignal.curvature(45, false, 1f) < 0f)
    }

    @Test
    fun curvatureScalesWithAngleAndCapsAtAFullTurn() {
        assertEquals(0.5f, NavRoadSignal.curvature(45, true, 1f), 0.001f)
        assertEquals(1f, NavRoadSignal.curvature(180, true, 1f), 0f)
        assertEquals(-1f, NavRoadSignal.curvature(-180, false, 1f), 0f)
    }

    @Test
    fun curvatureScalesWithUrgency() {
        assertEquals(0.25f, NavRoadSignal.curvature(90, true, 0.25f), 0.001f)
    }

    @Test
    fun laneCountIgnoresMissingOrZeroAndClampsTheTop() {
        assertNull(NavRoadSignal.laneCount(null))
        assertNull(NavRoadSignal.laneCount(0))
        assertEquals(2, NavRoadSignal.laneCount(2))
        assertEquals(NavRoadSignal.MAX_LANES, NavRoadSignal.laneCount(9))
    }
}
