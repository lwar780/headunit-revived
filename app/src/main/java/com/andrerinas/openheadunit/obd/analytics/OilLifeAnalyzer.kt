package com.andrerinas.openheadunit.obd.analytics

import com.andrerinas.openheadunit.obd.HealthAnalyzer
import com.andrerinas.openheadunit.obd.HealthSignal
import com.andrerinas.openheadunit.obd.ObdSample
import com.andrerinas.openheadunit.obd.Severity
import com.andrerinas.openheadunit.obd.pids.ObdPid
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Estimates oil service due distance from odometer-style distance PIDs.
 *
 * Distance source: latest [ObdPid.DISTANCE_SINCE_CLEAR], falling back to latest
 * [ObdPid.DISTANCE_WITH_MIL]. Neither present yields no signal.
 *
 * The service interval is assumed to be [INTERVAL_KM] (8000 km) and cycles with the
 * distance: `cycleKm = distance mod INTERVAL_KM`, `remaining = INTERVAL_KM - cycleKm`.
 * - remaining ≤ [DUE_SOON_KM] (800 km): WATCH, "Oil service due in ~N km".
 * - remaining ≤ 0: WARNING, "Oil service overdue by ~N km". Under modular arithmetic
 *   `remaining` is always in (0, INTERVAL_KM], so this guard is unreachable with the
 *   current inputs. It is kept so a baseline-aware distance can feed it later.
 *
 * Needs at least [MIN_SAMPLES] history entries. Never throws.
 */
class OilLifeAnalyzer : HealthAnalyzer {

    override val id: String = "oil.life"

    override fun analyze(history: List<ObdSample>): List<HealthSignal> = runCatching {
        if (history.size < MIN_SAMPLES) return@runCatching emptyList<HealthSignal>()

        val sinceClear = history.asReversed().firstNotNullOfOrNull { it.pids[ObdPid.DISTANCE_SINCE_CLEAR] }
        val distance: Double
        val source: String
        if (sinceClear != null) {
            distance = sinceClear
            source = "distance since codes were cleared"
        } else {
            val withMil = history.asReversed().firstNotNullOfOrNull { it.pids[ObdPid.DISTANCE_WITH_MIL] }
                ?: return@runCatching emptyList<HealthSignal>()
            distance = withMil
            source = "distance with MIL on"
        }

        val cycleKm = distance.coerceAtLeast(0.0) % INTERVAL_KM
        val remaining = INTERVAL_KM - cycleKm

        when {
            remaining <= 0.0 -> listOf(
                HealthSignal(
                    id = id,
                    title = "Oil service overdue by ~${(-remaining).roundToInt()} km",
                    detail = "Assumed ${INTERVAL_KM.toInt()} km service interval; $source is " +
                        "${distance.roundToInt()} km.",
                    severity = Severity.WARNING,
                    metric = -remaining,
                    unit = "km",
                ),
            )
            remaining <= DUE_SOON_KM -> listOf(
                HealthSignal(
                    id = id,
                    title = "Oil service due in ~${remaining.roundToInt()} km",
                    detail = "Assumed ${INTERVAL_KM.toInt()} km service interval; $source is " +
                        "${distance.roundToInt()} km, so ${remaining.roundToInt()} km remain in " +
                        "this cycle. Set your real schedule if the interval differs.",
                    severity = Severity.WATCH,
                    metric = remaining,
                    unit = "km",
                ),
            )
            else -> emptyList<HealthSignal>()
        }
    }.getOrDefault(emptyList())

    companion object {
        /** Minimum history entries before any signal may fire. */
        const val MIN_SAMPLES = 10

        /** Assumed oil service interval in km. */
        const val INTERVAL_KM = 8000.0

        /** Distance remaining at which the service is flagged as due soon. */
        const val DUE_SOON_KM = 800.0
    }
}
