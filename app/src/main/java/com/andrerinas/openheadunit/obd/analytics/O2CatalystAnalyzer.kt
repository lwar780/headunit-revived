package com.andrerinas.openheadunit.obd.analytics

import com.andrerinas.openheadunit.obd.HealthAnalyzer
import com.andrerinas.openheadunit.obd.HealthSignal
import com.andrerinas.openheadunit.obd.ObdSample
import com.andrerinas.openheadunit.obd.Severity
import com.andrerinas.openheadunit.obd.pids.ObdPid
import java.util.Locale
import kotlin.math.abs

/**
 * O2 sensor responsiveness and fuel-trim drift from [ObdPid.O2_B1S1] voltage and
 * [ObdPid.FUEL_TRIM_LONG_1] (falls back to [ObdPid.FUEL_TRIM_SHORT_1] when long-term is
 * absent).
 *
 * Over the last [RECENT_WINDOW] samples:
 * - Switches are rich/lean crossings of 0.45 V. Fewer than [LAZY_MAX_SWITCHES] with at least
 *   [MIN_SAMPLES] O2 readings means a lazy (slow) sensor.
 * - Trim magnitude is "sustained" when at least 60% of trim readings reach the threshold.
 *
 * Emits at most one signal:
 * 1. |trim| ≥ 15% sustained: WARNING, sensor or catalyst aging.
 * 2. Lazy sensor and |trim| ≥ 10% sustained: WATCH, sensor responding slowly.
 *
 * Needs at least [MIN_SAMPLES] history entries and at least 3 trim readings. Never throws.
 */
class O2CatalystAnalyzer : HealthAnalyzer {

    override val id: String = "o2.catalyst"

    override fun analyze(history: List<ObdSample>): List<HealthSignal> = runCatching {
        if (history.size < MIN_SAMPLES) return@runCatching emptyList<HealthSignal>()

        val window = history.takeLast(RECENT_WINDOW)
        val o2 = window.mapNotNull { it.pids[ObdPid.O2_B1S1] }
        val longTerm = window.mapNotNull { it.pids[ObdPid.FUEL_TRIM_LONG_1] }
        val useLongTerm = longTerm.size >= MIN_SUBSET
        val trims = if (useLongTerm) {
            longTerm
        } else {
            window.mapNotNull { it.pids[ObdPid.FUEL_TRIM_SHORT_1] }
        }
        if (trims.size < MIN_SUBSET) return@runCatching emptyList<HealthSignal>()

        val trimLabel = if (useLongTerm) "long-term" else "short-term"
        val meanAbsTrim = trims.map { abs(it) }.average()
        val switches = countSwitches(o2)

        val highShare = share(trims, WARN_TRIM_PCT)
        if (highShare >= SUSTAIN) {
            return@runCatching listOf(
                HealthSignal(
                    id = id,
                    title = "O2 sensor or catalyst aging — emissions likely to fail soon",
                    detail = "${pct(highShare)}% of the last ${trims.size} $trimLabel fuel-trim " +
                        "readings exceed ±${WARN_TRIM_PCT.toInt()}%, averaging ${f1(meanAbsTrim)}% " +
                        "magnitude. The O2 sensor switched $switches times across ${o2.size} " +
                        "readings.",
                    severity = Severity.WARNING,
                    metric = meanAbsTrim,
                    unit = "%",
                ),
            )
        }

        val lazy = o2.size >= MIN_SAMPLES && switches < LAZY_MAX_SWITCHES
        if (lazy && share(trims, WATCH_TRIM_PCT) >= SUSTAIN) {
            return@runCatching listOf(
                HealthSignal(
                    id = id,
                    title = "O2 sensor responding slowly — monitor",
                    detail = "The O2 sensor switched only $switches times across ${o2.size} " +
                        "readings, and $trimLabel fuel trim averages ${f1(meanAbsTrim)}% " +
                        "magnitude. A lazy sensor often precedes a pre-CEL emissions fault.",
                    severity = Severity.WATCH,
                    metric = meanAbsTrim,
                    unit = "%",
                ),
            )
        }

        emptyList<HealthSignal>()
    }.getOrDefault(emptyList())

    /** Counts rich/lean transitions across consecutive readings using the 0.45 V threshold. */
    private fun countSwitches(volts: List<Double>): Int {
        var switches = 0
        var previousRich: Boolean? = null
        for (v in volts) {
            val rich = v > RICH_LEAN_V
            if (previousRich != null && previousRich != rich) switches++
            previousRich = rich
        }
        return switches
    }

    /** Fraction of values whose magnitude is at least [threshold]. */
    private fun share(values: List<Double>, threshold: Double): Double =
        values.count { abs(it) >= threshold }.toDouble() / values.size

    private fun pct(fraction: Double): Int = (fraction * 100).toInt()

    private fun f1(x: Double): String = String.format(Locale.US, "%.1f", x)

    companion object {
        /** Minimum history entries before any signal may fire. */
        const val MIN_SAMPLES = 10

        /** Minimum trim readings needed to judge sustainment. */
        private const val MIN_SUBSET = 3

        /** Number of most recent samples used for switch counting and trim statistics. */
        private const val RECENT_WINDOW = 60

        private const val RICH_LEAN_V = 0.45
        private const val LAZY_MAX_SWITCHES = 4
        private const val WARN_TRIM_PCT = 15.0
        private const val WATCH_TRIM_PCT = 10.0

        /** Fraction of readings that must agree for a condition to count as sustained. */
        private const val SUSTAIN = 0.6
    }
}
