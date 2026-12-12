package com.andrerinas.openheadunit.obd.ui

import com.andrerinas.openheadunit.obd.ObdSample
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class DrivingScoreTest {

    private fun sample(
        t: Long,
        rpm: Double? = null,
        speed: Double? = null,
        voltage: Double? = null,
    ): ObdSample {
        val pids = HashMap<String, Double>()
        if (rpm != null) pids[DrivingScore.PID_RPM] = rpm
        if (speed != null) pids[DrivingScore.PID_SPEED] = speed
        if (voltage != null) pids[DrivingScore.PID_VOLTAGE] = voltage
        return ObdSample(timestamp = t, pids = pids)
    }

    /** Smooth cruising: small speed and RPM steps, healthy charging voltage. */
    private fun healthyDrive(count: Int = 300): List<ObdSample> =
        (0 until count).map { i ->
            val speed = 50.0 + (i % 10) * 0.5
            val rpm = 1800.0 + speed * 20.0
            sample(i * 1000L, rpm = rpm, speed = speed, voltage = 14.2)
        }

    /**
     * Stop-start traffic (speed swings 0 to 60 km/h every sample), a long idle stretch,
     * then a low-voltage stretch under load. Every penalty is hit hard.
     */
    private fun harshAndIdleHeavy(): List<ObdSample> {
        val list = mutableListOf<ObdSample>()
        var t = 0L
        for (i in 0 until 40) {
            val moving = i % 2 == 1
            list += sample(
                t++,
                rpm = if (moving) 3000.0 else 1000.0,
                speed = if (moving) 60.0 else 0.0,
                voltage = 14.1,
            )
        }
        repeat(300) { list += sample(t++, rpm = 900.0, speed = 0.0, voltage = 14.1) }
        repeat(20) { list += sample(t++, rpm = 1500.0, speed = 40.0, voltage = 12.4) }
        return list
    }

    @Test
    fun emptyHistoryScoresPerfect() {
        assertThat(DrivingScore.score(emptyList())).isEqualTo(100)
    }

    @Test
    fun healthyDrivingScoresAtLeast90() {
        assertThat(DrivingScore.score(healthyDrive())).isAtLeast(90)
    }

    @Test
    fun harshAndIdleHeavyDrivingScoresAtMost70() {
        assertThat(DrivingScore.score(harshAndIdleHeavy())).isAtMost(70)
    }

    @Test
    fun harshInputPenaltyIsCapped() {
        // Speed flips 30 <-> 60 km/h every sample (never 0, so no idle penalty):
        // 99 harsh samples, capped at -20.
        val flips = (0 until 100).map { i ->
            sample(i * 1000L, rpm = 2000.0, speed = if (i % 2 == 0) 30.0 else 60.0)
        }
        assertThat(DrivingScore.score(flips)).isEqualTo(80)
    }

    @Test
    fun idlePenaltyIsCappedAt15() {
        // 10,000 idle samples would be -333 uncapped.
        val idle = (0 until 10_000).map { i -> sample(i * 1000L, rpm = 800.0, speed = 0.0) }
        assertThat(DrivingScore.score(idle)).isEqualTo(85)
    }

    @Test
    fun lowVoltageUnderLoadPenaltyIsCappedAt10() {
        val weak = (0 until 100).map { i -> sample(i * 1000L, rpm = 2200.0, speed = 60.0, voltage = 12.1) }
        assertThat(DrivingScore.score(weak)).isEqualTo(90)
    }

    @Test
    fun engineOffParkedIsNotPenalised() {
        val parked = (0 until 500).map { i -> sample(i * 1000L, rpm = 0.0, speed = 0.0, voltage = 12.4) }
        assertThat(DrivingScore.score(parked)).isEqualTo(100)
    }

    @Test
    fun missingPidsAreSkippedNotZeroed() {
        val sparse = (0 until 200).map { i -> sample(i * 1000L) }
        assertThat(DrivingScore.score(sparse)).isEqualTo(100)
    }

    @Test
    fun nonFiniteValuesDoNotThrowOrPenalise() {
        val junk = (0 until 50).map { i ->
            sample(i * 1000L, rpm = Double.NaN, speed = Double.POSITIVE_INFINITY, voltage = Double.NaN)
        }
        assertThat(DrivingScore.score(junk)).isEqualTo(100)
    }

    @Test
    fun scoreStaysWithinBounds() {
        val combined = harshAndIdleHeavy() + harshAndIdleHeavy()
        assertThat(DrivingScore.score(combined)).isAtLeast(0)
        assertThat(DrivingScore.score(combined)).isAtMost(100)
        assertThat(DrivingScore.score(combined)).isAtMost(70)
    }

    @Test
    fun gradeMapping() {
        assertThat(DrivingScore.grade(100)).isEqualTo("A")
        assertThat(DrivingScore.grade(95)).isEqualTo("A")
        assertThat(DrivingScore.grade(90)).isEqualTo("A")
        assertThat(DrivingScore.grade(89)).isEqualTo("B")
        assertThat(DrivingScore.grade(80)).isEqualTo("B")
        assertThat(DrivingScore.grade(79)).isEqualTo("C")
        assertThat(DrivingScore.grade(70)).isEqualTo("C")
        assertThat(DrivingScore.grade(69)).isEqualTo("D")
        assertThat(DrivingScore.grade(60)).isEqualTo("D")
        assertThat(DrivingScore.grade(59)).isEqualTo("F")
        assertThat(DrivingScore.grade(0)).isEqualTo("F")
    }
}
