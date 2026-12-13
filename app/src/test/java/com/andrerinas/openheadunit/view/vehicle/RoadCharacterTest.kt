package com.andrerinas.openheadunit.view.vehicle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RoadCharacterTest {

    @Test
    fun parkedVehicleIsStaticCity() {
        val c = RoadCharacter.from(null, curvature = 0f, moving = false)
        assertEquals(RoadClass.CITY, c.roadClass)
        assertEquals(0f, c.curveAmplitude, 1e-6f)
    }

    @Test
    fun speedBandsMapToClasses() {
        assertEquals(RoadClass.CITY, RoadCharacter.from(20f, 0f, true).roadClass)
        assertEquals(RoadClass.CITY, RoadCharacter.from(39.9f, 0f, true).roadClass)
        assertEquals(RoadClass.SUBURBAN, RoadCharacter.from(50f, 0f, true).roadClass)
        assertEquals(RoadClass.HIGHWAY, RoadCharacter.from(100f, 0f, true).roadClass)
    }

    @Test
    fun eachClassLooksDifferent() {
        val city = RoadCharacter.from(20f, 0f, true)
        val suburban = RoadCharacter.from(55f, 0f, true)
        val highway = RoadCharacter.from(100f, 0f, true)

        assertNotEquals(city, suburban)
        assertNotEquals(suburban, highway)
        assertNotEquals(city, highway)

        assertTrue("dash density must increase with class", city.dashDensity < suburban.dashDensity)
        assertTrue("shoulder must widen with class", city.shoulderWidth < suburban.shoulderWidth)
        assertTrue("shoulder must widen on highway", suburban.shoulderWidth < highway.shoulderWidth)
        assertTrue("lanes increase with class", city.laneCount < suburban.laneCount)
        assertTrue("lanes increase on highway", suburban.laneCount < highway.laneCount)
    }

    @Test
    fun curveAmplitudeScalesWithAbsoluteCurvature() {
        val straight = RoadCharacter.from(60f, 0f, true)
        val mild = RoadCharacter.from(60f, 0.3f, true)
        val sharp = RoadCharacter.from(60f, 0.9f, true)
        val max = RoadCharacter.from(60f, 5f, true)

        assertEquals(straight.curveAmplitude, 0f, 1e-6f)
        assertEquals(mild.curveAmplitude, 0.3f, 1e-6f)
        assertEquals(sharp.curveAmplitude, 0.9f, 1e-6f)
        assertEquals(max.curveAmplitude, 1f, 1e-6f) // clamped

        assertTrue(straight.curveAmplitude < mild.curveAmplitude)
        assertTrue(mild.curveAmplitude < sharp.curveAmplitude)

        // negative curvature scales by magnitude
        val negative = RoadCharacter.from(60f, -0.3f, true)
        assertEquals(mild.curveAmplitude, negative.curveAmplitude, 1e-6f)
    }

    @Test
    fun valuesStayInRange() {
        val c = RoadCharacter.from(120f, -0.5f, true)
        assertTrue(c.dashDensity in 0f..1f)
        assertTrue(c.shoulderWidth in 0f..1f)
        assertTrue(c.curveAmplitude in 0f..1f)
    }
}