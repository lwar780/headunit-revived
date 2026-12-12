package com.andrerinas.openheadunit.obd.analytics

import com.andrerinas.openheadunit.obd.HealthAnalyzer
import com.andrerinas.openheadunit.obd.HealthSignal
import com.andrerinas.openheadunit.obd.ObdSample
import com.andrerinas.openheadunit.obd.Severity
import com.andrerinas.openheadunit.obd.pids.ObdPid
import java.util.Locale

/**
 * Battery and alternator health from control-module voltage ([ObdPid.CONTROL_MODULE_VOLTAGE])
 * and engine speed ([ObdPid.RPM]).
 *
 * Engine-off samples are those with RPM == 0. Running samples are those at 1500-3000 rpm.
 * Emits at most one signal, in this priority:
 * 1. Alternator dying: at least 60% of running samples below 13.2 V, and at least 60% of
 *    samples above 1000 rpm at or below 13.0 V. CRITICAL if engine-off average is below
 *    12.0 V, otherwise WARNING.
 * 2. Weak battery: engine-off average below 12.2 V. WARNING.
 *
 * Needs at least [MIN_SAMPLES] history entries. Missing PIDs or sparse subsets yield no
 * signal. Never throws.
 */
class AlternatorBatteryAnalyzer : HealthAnalyzer {

    override val id: String = "alternator.battery"

    override fun analyze(history: List<ObdSample>): List<HealthSignal> = runCatching {
        if (history.size < MIN_SAMPLES) return@runCatching emptyList<HealthSignal>()

        val readings = history.mapNotNull { s ->
            val rpm = s.pids[ObdPid.RPM] ?: return@mapNotNull null
            val volts = s.pids[ObdPid.CONTROL_MODULE_VOLTAGE] ?: return@mapNotNull null
            Reading(rpm, volts)
        }
        val engineOff = readings.filter { it.rpm == 0.0 }.map { it.volts }
        val running = readings.filter { it.rpm in RUNNING_RPM }
        val highRpm = readings.filter { it.rpm > HIGH_RPM }

        val meanOff: Double? = engineOff.takeIf { it.size >= MIN_SUBSET }?.average()
        val sagged = running.size >= MIN_SUBSET &&
            running.count { it.volts < RUNNING_SAG_V }.toDouble() / running.size >= SUSTAIN
        val highLow = highRpm.size >= MIN_SUBSET &&
            highRpm.count { it.volts <= HIGH_RPM_LOW_V }.toDouble() / highRpm.size >= SUSTAIN

        if (sagged && highLow) {
            val runningVolts = running.map { it.volts }
            val runningMean = runningVolts.average()
            val variance = runningVolts.map { (it - runningMean) * (it - runningMean) }.average()
            val r = correlation(running)
            val lowRunningPct = running.count { it.volts < RUNNING_SAG_V } * 100 / running.size
            val lowHighPct = highRpm.count { it.volts <= HIGH_RPM_LOW_V } * 100 / highRpm.size
            val critical = meanOff != null && meanOff < CRITICAL_OFF_V
            return@runCatching listOf(
                HealthSignal(
                    id = id,
                    title = "Alternator dying — get it checked",
                    detail = "Running voltage averages ${f2(runningMean)} V at 1500–3000 rpm; " +
                        "$lowRunningPct% of those samples sit below 13.2 V and $lowHighPct% of " +
                        "samples above 1000 rpm are at or below 13.0 V. Healthy charging holds " +
                        "13.5–14.7 V. Voltage variance ${f2(variance)} V², RPM–voltage correlation " +
                        "r=${r?.let { f2(it) } ?: "n/a"}. Engine-off average: " +
                        "${meanOff?.let { "${f2(it)} V" } ?: "n/a"}.",
                    severity = if (critical) Severity.CRITICAL else Severity.WARNING,
                    metric = runningMean,
                    unit = "V",
                ),
            )
        }

        if (meanOff != null && meanOff < WEAK_BATTERY_V) {
            return@runCatching listOf(
                HealthSignal(
                    id = id,
                    title = "Battery is weak — expect hard starts",
                    detail = "Engine-off voltage averages ${f2(meanOff)} V over ${engineOff.size} " +
                        "samples. Healthy resting battery reads about 12.4–12.8 V; below 12.2 V " +
                        "starts are likely to be hard.",
                    severity = Severity.WARNING,
                    metric = meanOff,
                    unit = "V",
                ),
            )
        }

        emptyList<HealthSignal>()
    }.getOrDefault(emptyList())

    /** Pearson correlation between RPM and voltage. Null when undefined (too few or flat data). */
    private fun correlation(samples: List<Reading>): Double? {
        if (samples.size < 2) return null
        val meanRpm = samples.map { it.rpm }.average()
        val meanV = samples.map { it.volts }.average()
        var cov = 0.0
        var varRpm = 0.0
        var varV = 0.0
        for (s in samples) {
            val dr = s.rpm - meanRpm
            val dv = s.volts - meanV
            cov += dr * dv
            varRpm += dr * dr
            varV += dv * dv
        }
        val denom = kotlin.math.sqrt(varRpm * varV)
        return if (denom == 0.0) null else cov / denom
    }

    private fun f2(x: Double): String = String.format(Locale.US, "%.2f", x)

    private data class Reading(val rpm: Double, val volts: Double)

    companion object {
        /** Minimum history entries before any signal may fire. */
        const val MIN_SAMPLES = 10

        /** Minimum samples in a subset (engine-off, running, high-RPM) to trust its statistics. */
        private const val MIN_SUBSET = 3

        private const val WEAK_BATTERY_V = 12.2
        private const val CRITICAL_OFF_V = 12.0
        private const val RUNNING_SAG_V = 13.2
        private const val HIGH_RPM_LOW_V = 13.0
        private const val HIGH_RPM = 1000.0

        /** Fraction of samples that must agree for a condition to count as sustained. */
        private const val SUSTAIN = 0.6

        private val RUNNING_RPM = 1500.0..3000.0
    }
}
