package com.andrerinas.openheadunit.dashcam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DashcamPolicyTest {

    @Test
    fun windowOnlyAcceptsTheOfferedChoices() {
        assertEquals(20, DashcamPolicy.clampWindow(null))
        assertEquals(30, DashcamPolicy.clampWindow(30))
        assertEquals(20, DashcamPolicy.clampWindow(17))
    }

    @Test
    fun segmentsCoverTheWholeWindowPlusOneForSafety() {
        assertEquals(1, DashcamPolicy.segmentsForWindow(10))
        assertEquals(2, DashcamPolicy.segmentsForWindow(20))
        assertEquals(3, DashcamPolicy.segmentsForWindow(30))
        assertEquals(6, DashcamPolicy.segmentsForWindow(60))
    }

    @Test
    fun postEventSecondsStayInRange() {
        assertEquals(15, DashcamPolicy.clampPost(null))
        assertEquals(0, DashcamPolicy.clampPost(-4))
        assertEquals(DashcamPolicy.MAX_POST_SECONDS, DashcamPolicy.clampPost(500))
    }

    @Test
    fun hotBatteryStopsRecordingAndUnknownTemperatureDoesNot() {
        assertTrue(DashcamPolicy.shouldRecord(null))
        assertTrue(DashcamPolicy.shouldRecord(400))
        assertFalse(DashcamPolicy.shouldRecord(DashcamPolicy.THERMAL_LIMIT_TENTHS_C))
        assertFalse(DashcamPolicy.shouldRecord(520))
    }

    @Test
    fun budgetDeletesOldestFirstUntilItFits() {
        val files = listOf(
            StoredClip("a", 100, 1),
            StoredClip("b", 100, 2),
            StoredClip("c", 100, 3),
        )
        assertEquals(listOf("a"), DashcamPolicy.overBudget(files, 250))
        assertEquals(listOf("a", "b"), DashcamPolicy.overBudget(files, 120))
        assertEquals(emptyList<String>(), DashcamPolicy.overBudget(files, 300))
    }
}

class BumpDetectorTest {

    @Test
    fun gravityAtAnyAngleIsNotABump() {
        val detector = BumpDetector()
        assertFalse(detector.onSample(0f, 0f, 9.80665f, 0))
        assertFalse(detector.onSample(9.80665f, 0f, 0f, 100))
        assertFalse(detector.onSample(5.6f, 5.6f, 5.6f, 200))
    }

    @Test
    fun aHardJoltFiresOnce() {
        val detector = BumpDetector(thresholdG = 2.2f)
        val impact = 9.80665f * 3.5f
        assertTrue(detector.onSample(0f, 0f, impact, 1_000))
        assertFalse("debounce must swallow the next samples", detector.onSample(0f, 0f, impact, 1_200))
        assertTrue("a second bump after the debounce counts", detector.onSample(0f, 0f, impact, 5_000))
    }

    @Test
    fun peakTracksTheLargestJoltAndResetClearsIt() {
        val detector = BumpDetector()
        detector.onSample(0f, 0f, 9.80665f * 2f, 0)
        assertTrue(detector.peakG > 0.9f)
        detector.reset()
        assertEquals(0f, detector.peakG, 0f)
    }
}
