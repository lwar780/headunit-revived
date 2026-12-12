package com.andrerinas.openheadunit.obd.ui

import com.andrerinas.openheadunit.obd.ObdSample
import kotlin.math.abs

/**
 * Driving score: a 0..100 gamification number in the spirit of Tesla's Safety and Efficiency
 * scores. Its purpose is feedback, not judgement. It rewards smooth throttle and brake inputs,
 * avoiding long idling, and keeping the charging system healthy under load, so a driver can
 * watch the score climb over a trip and see which habit moves it.
 *
 * The adapter does not report acceleration, so every deduction is a heuristic proxy computed
 * from [ObdSample.pids] alone:
 *  - Harsh inputs: a sample whose SPEED changed by more than [HARSH_SPEED_DELTA_KMH] or whose
 *    RPM changed by more than [HARSH_RPM_DELTA] since the previous sample. -2 each, max -20.
 *  - Long idle: samples with RPM > 0 and SPEED == 0, counted cumulatively. -1 per
 *    [IDLE_SAMPLES_PER_POINT] samples, max -15.
 *  - Low voltage under load: control module voltage below [LOW_VOLTAGE_V] while RPM is above
 *    [LOW_VOLTAGE_MIN_RPM]. -1 per sample, max -10.
 *
 * Assumptions: [history] is chronological and roughly evenly sampled. A PID that is missing or
 * non-finite is skipped rather than read as zero, and it breaks the harsh-input comparison
 * chain. Pure function: no I/O, no Android APIs, never throws.
 */
object DrivingScore {

    /** Keys of [ObdSample.pids]. These match the ObdPid constant values (Mode 01 PIDs). */
    const val PID_RPM = "010C"
    const val PID_SPEED = "010D"
    const val PID_VOLTAGE = "0142"

    private const val MAX_SCORE = 100
    private const val MIN_SCORE = 0

    private const val HARSH_SPEED_DELTA_KMH = 10.0
    private const val HARSH_RPM_DELTA = 800.0
    private const val HARSH_PENALTY = 2
    private const val HARSH_CAP = 20

    private const val IDLE_SAMPLES_PER_POINT = 30
    private const val IDLE_CAP = 15

    private const val LOW_VOLTAGE_V = 13.0
    private const val LOW_VOLTAGE_MIN_RPM = 1000.0
    private const val LOW_VOLTAGE_CAP = 10

    /** Returns the score in 0..100. Empty history scores 100 (no evidence against the driver). */
    fun score(history: List<ObdSample>): Int {
        if (history.isEmpty()) return MAX_SCORE

        var harshSamples = 0
        var idleSamples = 0
        var lowVoltageSamples = 0
        var lastRpm: Double? = null
        var lastSpeed: Double? = null

        for (sample in history) {
            val rpm = finiteOrNull(sample.pids[PID_RPM])
            val speed = finiteOrNull(sample.pids[PID_SPEED])
            val voltage = finiteOrNull(sample.pids[PID_VOLTAGE])

            if (rpm != null && speed != null) {
                val prevRpm = lastRpm
                val prevSpeed = lastSpeed
                if (prevRpm != null && prevSpeed != null &&
                    (abs(speed - prevSpeed) > HARSH_SPEED_DELTA_KMH || abs(rpm - prevRpm) > HARSH_RPM_DELTA)
                ) {
                    harshSamples++
                }
                if (rpm > 0.0 && speed == 0.0) idleSamples++
                lastRpm = rpm
                lastSpeed = speed
            } else {
                lastRpm = null
                lastSpeed = null
            }

            if (voltage != null && rpm != null && voltage < LOW_VOLTAGE_V && rpm > LOW_VOLTAGE_MIN_RPM) {
                lowVoltageSamples++
            }
        }

        val deductions =
            minOf(harshSamples * HARSH_PENALTY, HARSH_CAP) +
                minOf(idleSamples / IDLE_SAMPLES_PER_POINT, IDLE_CAP) +
                minOf(lowVoltageSamples, LOW_VOLTAGE_CAP)

        return (MAX_SCORE - deductions).coerceIn(MIN_SCORE, MAX_SCORE)
    }

    /** A=90+, B=80+, C=70+, D=60+, otherwise F. */
    fun grade(score: Int): String = when {
        score >= 90 -> "A"
        score >= 80 -> "B"
        score >= 70 -> "C"
        score >= 60 -> "D"
        else -> "F"
    }

    private fun finiteOrNull(value: Double?): Double? =
        if (value != null && value.isFinite()) value else null
}
