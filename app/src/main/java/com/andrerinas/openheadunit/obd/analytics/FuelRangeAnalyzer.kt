package com.andrerinas.openheadunit.obd.analytics

import com.andrerinas.openheadunit.obd.HealthAnalyzer
import com.andrerinas.openheadunit.obd.HealthSignal
import com.andrerinas.openheadunit.obd.ObdSample
import com.andrerinas.openheadunit.obd.Severity
import com.andrerinas.openheadunit.obd.pids.ObdPid
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Distance-to-empty estimate from fuel level ([ObdPid.FUEL_LEVEL]), mass air flow
 * ([ObdPid.MAF]) and vehicle speed ([ObdPid.SPEED]).
 *
 * How the numbers come about:
 * 1. Fuel left = tankCapacityLiters * FUEL_LEVEL% / 100.
 * 2. Consumption: MAF reports air in g/s. Gasoline burns stoichiometrically at 14.7 g air per g fuel, so
 *    fuel g/s = MAF / 14.7, liters per hour = fuel g/s * 3600 / 745 (gasoline density 745 g/L), and
 *    L/100 km = liters per hour / speed * 100 for each sample where speed >= [MIN_SPEED_KMH]. The
 *    samples are smoothed with an EWMA (alpha [EWMA_ALPHA]) so a single noisy MAF or speed reading
 *    cannot swing the estimate.
 * 3. Range km = fuel left / (L/100 km) * 100.
 *
 * When MAF is unavailable the estimate falls back to [DEFAULT_L_PER_100KM], a typical petrol car
 * figure, and says so in the detail; a wrong-but-honest range beats no range at all. No estimate is
 * emitted at all when fuel level is <= 0 (nothing to measure) or the engine is off (RPM == 0, so any
 * range is stale).
 *
 * One signal per [analyze] call: INFO above [WATCH_KM], WATCH below it, WARNING below [WARNING_KM].
 * Repeats are deduped downstream by AlertEngine, so this analyzer only reports the current state.
 *
 * Pure: tank size injected, no Android APIs, never throws.
 */
class FuelRangeAnalyzer(
    private val tankCapacityLiters: Int = DEFAULT_TANK_LITERS,
) : HealthAnalyzer {

    override val id: String = "fuel.range"

    override fun analyze(history: List<ObdSample>): List<HealthSignal> = runCatching {
        val withFuel = history.filter { it.pids[ObdPid.FUEL_LEVEL] != null }
        if (withFuel.size < MIN_SAMPLES) return@runCatching emptyList<HealthSignal>()

        val latest = withFuel.last()
        val fuelPercent = latest.pids.getValue(ObdPid.FUEL_LEVEL)
        if (fuelPercent <= 0.0) return@runCatching emptyList<HealthSignal>()

        val rpm = latest.pids[ObdPid.RPM]
        if (rpm != null && rpm == 0.0) return@runCatching emptyList<HealthSignal>()

        val lPer100km = consumption(history) ?: return@runCatching emptyList<HealthSignal>()
        val litersLeft = tankCapacityLiters * fuelPercent / 100.0
        val rangeKm = litersLeft / lPer100km * 100.0

        val mafNote = if (mafAvailable(history)) "" else
            " MAF is unavailable, so this uses a typical $DEFAULT_L_PER_100KM L/100 km estimate."

        listOf(
            HealthSignal(
                id = id,
                title = title(rangeKm),
                detail = "About ${km(rangeKm)} km of range: ${litersLeft.rounded(1)} L left of a " +
                    "$tankCapacityLiters L tank (${fuelPercent.rounded(0)}%), burning about " +
                    "${lPer100km.rounded(1)} L/100 km.$mafNote",
                severity = severityOf(rangeKm),
                metric = rangeKm,
                unit = "km",
            ),
        )
    }.getOrDefault(emptyList())

    private fun mafAvailable(history: List<ObdSample>): Boolean = history.any { it.pids[ObdPid.MAF] != null }

    /** Smoothed liters per 100 km from MAF+speed samples, or the fallback when MAF never appears. */
    private fun consumption(history: List<ObdSample>): Double? {
        var ewma: Double? = null
        for (sample in history) {
            val maf = sample.pids[ObdPid.MAF] ?: continue
            val speed = sample.pids[ObdPid.SPEED] ?: continue
            if (speed < MIN_SPEED_KMH) continue
            val per100 = fuelLitersPerHour(maf) / speed * 100.0
            if (!per100.isFinite() || per100 <= 0.0) continue
            ewma = if (ewma == null) per100 else ewma + EWMA_ALPHA * (per100 - ewma)
        }
        return ewma ?: if (mafAvailable(history)) null else DEFAULT_L_PER_100KM
    }

    /** Liters of gasoline burned per hour at [mafGps] grams of air per second. */
    private fun fuelLitersPerHour(mafGps: Double): Double =
        mafGps / AIR_FUEL_RATIO * SECONDS_PER_HOUR / GRAMS_PER_LITER

    private fun severityOf(rangeKm: Double): Severity = when {
        rangeKm < WARNING_KM -> Severity.WARNING
        rangeKm < WATCH_KM -> Severity.WATCH
        else -> Severity.INFO
    }

    private fun title(rangeKm: Double): String = when {
        rangeKm < WARNING_KM -> "Range ~${km(rangeKm)} km — refuel now"
        rangeKm < WATCH_KM -> "Range ~${km(rangeKm)} km — plan a stop"
        else -> "Range ~${km(rangeKm)} km"
    }

    private fun km(rangeKm: Double): String = rangeKm.roundToInt().toString()

    private fun Double.rounded(digits: Int): String = String.format(Locale.US, "%.${digits}f", this)

    companion object {
        /** Minimum fuel-level samples before any signal may fire; below this the tank level is not yet settled. */
        const val MIN_SAMPLES = 5

        /** Fallback tank size when the caller does not inject one; matches the Settings default. */
        private const val DEFAULT_TANK_LITERS = 55

        /** Below this the range warning becomes an alarm: roughly the last bar of a typical tank. */
        private const val WARNING_KM = 30.0

        /** Below this the driver should be planning a stop; a highway stretch without an exit is ~60 km. */
        private const val WATCH_KM = 60.0

        /** Typical petrol car consumption, used when MAF is missing. */
        private const val DEFAULT_L_PER_100KM = 7.0

        /** Stoichiometric air:fuel mass ratio for gasoline. */
        private const val AIR_FUEL_RATIO = 14.7

        /** Gasoline density in g/L (0.745 kg/L). */
        private const val GRAMS_PER_LITER = 745.0

        private const val SECONDS_PER_HOUR = 3600.0

        /** EWMA weight for the newest sample. 0.2 keeps ~5 samples of memory: responsive but noise-proof. */
        private const val EWMA_ALPHA = 0.2

        /** Speeds at or below this are idling or crawling; the L/100 km math degenerates there. */
        private const val MIN_SPEED_KMH = 10.0
    }
}