package com.andrerinas.openheadunit.theme

import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import android.app.Application
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ThemeColorMathTest {

    private fun assertColorNear(expected: Int, actual: Int, tolerance: Int, message: String) {
        assertChannelNear(Color.alpha(expected), Color.alpha(actual), tolerance, "$message alpha")
        assertChannelNear(Color.red(expected), Color.red(actual), tolerance, "$message red")
        assertChannelNear(Color.green(expected), Color.green(actual), tolerance, "$message green")
        assertChannelNear(Color.blue(expected), Color.blue(actual), tolerance, "$message blue")
    }

    private fun assertChannelNear(expected: Int, actual: Int, tolerance: Int, label: String) {
        assertTrue(
            "$label: expected $expected +/- $tolerance but was $actual",
            kotlin.math.abs(expected - actual) <= tolerance
        )
    }

    @Test
    fun hueShiftZeroIsIdentity() {
        val colors = intArrayOf(
            0xFF2F6FED.toInt(),
            0xFF5E9E7E.toInt(),
            0xFFE8431F.toInt(),
            0xFFFFFFFF.toInt(),
            0xFF000000.toInt()
        )
        for (color in colors) {
            assertEquals(color, ThemeColorMath.hueShift(color, 0))
        }
    }

    @Test
    fun hueShiftRoundTripReturnsOriginalColor() {
        val colors = intArrayOf(
            0xFF2F6FED.toInt(),
            0xFF8FA8E0.toInt(),
            0xFF5E9E7E.toInt(),
            0xFFE8431F.toInt(),
            0xFFC7B6E8.toInt()
        )
        for (color in colors) {
            val there = ThemeColorMath.hueShift(color, 180)
            val back = ThemeColorMath.hueShift(there, -180)
            assertColorNear(color, back, 2, "round trip for ${Integer.toHexString(color)}")
        }
    }

    @Test
    fun hueShiftKeepsOpaqueAlpha() {
        val color = 0xFF2F6FED.toInt()
        assertEquals(0xFF, Color.alpha(ThemeColorMath.hueShift(color, 90)))
    }

    @Test
    fun blendEndpointsReturnInputs() {
        val a = 0xFF3366CC.toInt()
        val b = 0xFFCC3366.toInt()
        assertEquals(a, ThemeColorMath.blend(a, b, 0f))
        assertEquals(b, ThemeColorMath.blend(a, b, 1f))
    }

    @Test
    fun blendClampsOutOfRangeT() {
        val a = 0xFF3366CC.toInt()
        val b = 0xFFCC3366.toInt()
        assertEquals(a, ThemeColorMath.blend(a, b, -3f))
        assertEquals(b, ThemeColorMath.blend(a, b, 7f))
    }

    @Test
    fun blendHalfIsBetweenInputs() {
        val a = 0xFF102030.toInt()
        val b = 0xFFE0C090.toInt()
        val mid = ThemeColorMath.blend(a, b, 0.5f)
        assertChannelBetween(Color.red(a), Color.red(b), Color.red(mid), "red")
        assertChannelBetween(Color.green(a), Color.green(b), Color.green(mid), "green")
        assertChannelBetween(Color.blue(a), Color.blue(b), Color.blue(mid), "blue")
    }

    private fun assertChannelBetween(a: Int, b: Int, actual: Int, name: String) {
        val low = minOf(a, b)
        val high = maxOf(a, b)
        assertTrue(
            "$name channel $actual outside [$low, $high]",
            actual in low..high
        )
    }
}
