package com.andrerinas.openheadunit.view.vehicle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JUnit tests for the vehicle glyph math: no Android deps, only primitives.
 * Covers RoadGlyph.dashes phase behavior, anchors coercion, and CarGlyph geometry sanity.
 */
class VehicleGlyphTest {

    // --- RoadGlyph.anchors ---

    @Test
    fun anchorsStraightIsCentered() {
        val (horizonX, midX, bottomHalf) = RoadGlyph.anchors(0f)
        assertEquals(RoadGlyph.BASE_W / 2f, horizonX, 0.001f)
        assertEquals(RoadGlyph.BASE_W / 2f, midX, 0.001f)
        assertEquals(42f, bottomHalf, 0.001f)
    }

    @Test
    fun anchorsCurvatureSlidesHorizonMoreThanMid() {
        val right = RoadGlyph.anchors(1f)
        val left = RoadGlyph.anchors(-1f)
        assertEquals(68f, right.first, 0.001f)
        assertEquals(58f, right.second, 0.001f)
        assertEquals(32f, left.first, 0.001f)
        assertEquals(42f, left.second, 0.001f)
        // Bottom half-width never depends on curvature.
        assertEquals(right.third, left.third, 0.001f)
    }

    @Test
    fun anchorsCoercedBeyondUnitRange() {
        val atOne = RoadGlyph.anchors(1f)
        val beyond = RoadGlyph.anchors(2f)
        assertEquals(atOne.first, beyond.first, 0.0001f)
        assertEquals(atOne.second, beyond.second, 0.0001f)
        val atMinusOne = RoadGlyph.anchors(-1f)
        val wayBeyond = RoadGlyph.anchors(-5f)
        assertEquals(atMinusOne.first, wayBeyond.first, 0.0001f)
        assertEquals(atMinusOne.second, wayBeyond.second, 0.0001f)
    }

    // --- RoadGlyph.dashes ---

    @Test
    fun dashesScrollIsPeriodic() {
        val period = 24f // DASH 14 + GAP 10
        val base = RoadGlyph.dashes(7f)
        val shifted = RoadGlyph.dashes(7f + period)
        val back = RoadGlyph.dashes(7f - period)
        assertEquals(base.size, shifted.size)
        for (i in base.indices) {
            assertEquals(base[i][0], shifted[i][0], 0.0001f)
            assertEquals(base[i][1], shifted[i][1], 0.0001f)
            assertEquals(base[i][0], back[i][0], 0.0001f)
        }
    }

    @Test
    fun dashesScrollShiftsDashTops() {
        // scroll 6 shifts subsequent dash tops by 6; the first dash is clamped at the
        // horizon so compare an unclamped one (index 1).
        val d0 = RoadGlyph.dashes(0f)
        val d6 = RoadGlyph.dashes(6f)
        assertTrue(d0.isNotEmpty() && d6.isNotEmpty())
        assertEquals(d0[1][0] - 6f, d6[1][0], 0.001f)
        assertNotEquals(d0[1][1], d6[1][1])
    }

    @Test
    fun dashesFirstDashClampedAtHorizon() {
        // scroll 6: raw dash would start at HORIZON_Y - 6 = 24, clipped up to HORIZON_Y,
        // and shortened to DASH - phase = 8 at the bottom.
        val d = RoadGlyph.dashes(6f)
        assertEquals(RoadGlyph.HORIZON_Y, d[0][0], 0.001f)
        assertEquals(RoadGlyph.HORIZON_Y + 8f, d[0][1], 0.001f)
    }

    @Test
    fun dashesStayWithinBoxAndOrdered() {
        for (scroll in listOf(0f, 5f, 12f, 23f, 100f, -30f)) {
            val dashes = RoadGlyph.dashes(scroll)
            var prevTop = RoadGlyph.HORIZON_Y - 1f
            for (seg in dashes) {
                assertTrue(seg[0] >= RoadGlyph.HORIZON_Y - 0.001f)
                assertTrue(seg[1] <= RoadGlyph.BASE_H + 0.001f)
                assertTrue(seg[1] > seg[0])
                assertTrue(seg[0] >= prevTop)
                prevTop = seg[0]
            }
        }
    }

    @Test
    fun dashesRespectsMaxDashes() {
        assertTrue(RoadGlyph.dashes(0f, maxDashes = 1).size <= 1)
        assertTrue(RoadGlyph.dashes(0f, maxDashes = 2).size == 2)
        assertTrue(RoadGlyph.dashes(0f).size == 6)
    }

    // --- CarGlyph geometry sanity ---

    @Test
    fun carBodyIsPositiveAndInset() {
        val body = CarGlyph.bodyRect(100f, 200f)
        assertEquals(14f, body.left, 0.001f)
        assertEquals(6f, body.top, 0.001f)
        assertEquals(86f, body.right, 0.001f)
        assertEquals(194f, body.bottom, 0.001f)
        assertTrue(body.right > body.left)
        assertTrue(body.bottom > body.top)
        // Scales linearly with the box.
        val scaled = CarGlyph.bodyRect(200f, 400f)
        assertEquals(28f, scaled.left, 0.001f)
        assertEquals(12f, scaled.top, 0.001f)
    }

    @Test
    fun carWheelsArePositiveAndFitVerticallyInsideBody() {
        val w = 100f
        val h = 200f
        val body = CarGlyph.bodyRect(w, h)
        val wheels = CarGlyph.wheelRects(w, h)
        assertEquals(4, wheels.size)
        for (wheel in wheels) {
            assertTrue(wheel.right > wheel.left)
            assertTrue(wheel.bottom > wheel.top)
            // Vertically inside the body box; horizontally only the small outset outside.
            assertTrue(wheel.top >= body.top - 0.001f)
            assertTrue(wheel.bottom <= body.bottom + 0.001f)
            assertTrue(wheel.left >= body.left - 7f)
            assertTrue(wheel.right <= body.right + 7f)
        }
        // Outer pair pokes WHEEL_OUT (6) beyond the body sides.
        assertEquals(body.left - 6f, wheels[0].left, 0.001f)
        assertEquals(body.right + 6f, wheels[1].right, 0.001f)
    }

    @Test
    fun carCornerAndHoodSanity() {
        assertEquals(26f, CarGlyph.cornerRadius(100f), 0.001f)
        assertTrue(CarGlyph.cornerRadius(10f) <= 5f) // never an ellipse
        assertEquals(52f, CarGlyph.hoodLineY(200f), 0.001f)
        assertTrue(CarGlyph.hoodLineY(200f) in 0f..200f)
    }
}