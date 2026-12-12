package com.andrerinas.openheadunit.obd.analytics

import com.andrerinas.openheadunit.obd.HealthAnalyzer
import com.andrerinas.openheadunit.obd.HealthSignal
import com.andrerinas.openheadunit.obd.ObdSample
import com.andrerinas.openheadunit.obd.Severity

/**
 * Trend analysis of pending diagnostic trouble codes ([ObdSample.dtcPending]). Pending codes
 * are set before the check-engine light comes on, so a trend gives early warning.
 *
 * Over the last [RECENT_WINDOW] samples:
 * 1. A code present in at least [PERSISTENT_MIN] of those samples: WARNING, check soon.
 * 2. Otherwise a code present in at least [NEW_MIN] recent samples and absent from the
 *    older history: WATCH, new pending code. Needs at least [MIN_SAMPLES] older samples as
 *    a baseline.
 *
 * Emits at most one signal. A single reading never fires (trend evidence only). Needs at
 * least [MIN_SAMPLES] history entries. Never throws.
 */
class DtcPreMonitorAnalyzer : HealthAnalyzer {

    override val id: String = "dtc.premonitor"

    override fun analyze(history: List<ObdSample>): List<HealthSignal> = runCatching {
        if (history.size < MIN_SAMPLES) return@runCatching emptyList<HealthSignal>()

        val recent = history.takeLast(RECENT_WINDOW)
        val older = history.dropLast(recent.size)
        val recentCounts: Map<String, Int> = recent
            .flatMap { it.dtcPending.distinct() }
            .groupingBy { it }
            .eachCount()

        val persistent = recentCounts.filterValues { it >= PERSISTENT_MIN }.keys.sorted()
        if (persistent.isNotEmpty()) {
            val detail = persistent.joinToString("; ") {
                "$it pending in ${recentCounts.getValue(it)} of last ${recent.size} samples"
            }
            return@runCatching listOf(
                HealthSignal(
                    id = id,
                    title = "Pending code(s) ${persistent.joinToString(", ")} appearing — " +
                        "check soon before the light comes on",
                    detail = detail,
                    severity = Severity.WARNING,
                    metric = persistent.maxOf { recentCounts.getValue(it) }.toDouble(),
                    unit = "samples",
                ),
            )
        }

        if (older.size >= MIN_SAMPLES) {
            val olderCodes = older.flatMapTo(HashSet()) { it.dtcPending }
            val newCodes = recentCounts
                .filter { (code, n) -> n >= NEW_MIN && code !in olderCodes }
                .keys
                .sorted()
            if (newCodes.isNotEmpty()) {
                return@runCatching listOf(
                    HealthSignal(
                        id = id,
                        title = "New pending code(s) ${newCodes.joinToString(", ")} — monitor " +
                            "before it turns into a warning light",
                        detail = "${newCodes.joinToString(", ")} seen in " +
                            "${newCodes.maxOf { recentCounts.getValue(it) }} of last " +
                            "${recent.size} samples; not present in the earlier ${older.size} samples.",
                        severity = Severity.WATCH,
                        metric = newCodes.maxOf { recentCounts.getValue(it) }.toDouble(),
                        unit = "samples",
                    ),
                )
            }
        }

        emptyList<HealthSignal>()
    }.getOrDefault(emptyList())

    companion object {
        /** Minimum history entries before any signal may fire. */
        const val MIN_SAMPLES = 10

        /** Number of most recent samples used for the trend. */
        private const val RECENT_WINDOW = 20

        /** Recent samples a code must appear in to count as persistent. */
        private const val PERSISTENT_MIN = 3

        /** Recent samples a code must appear in to count as new (not a single blip). */
        private const val NEW_MIN = 2
    }
}
