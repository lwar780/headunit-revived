package com.andrerinas.openheadunit.obd.protocol

/**
 * Chooses the delay between poll cycles. Pure and deterministic: no clocks, no I/O.
 *
 * Rules, in priority order:
 * 1. Any pending DTCs (`pendingDtcCount > 0`) -> [URGENT_INTERVAL_MS] (500 ms), so new codes are
 *    re-checked quickly.
 * 2. Otherwise the base interval doubles for each consecutive cycle that produced no usable
 *    sample (`cycleCount`). `cycleCount == 0` yields the base interval. The result is capped at
 *    [MAX_INTERVAL_MS] (5000 ms); the base is clamped to the same cap.
 *
 * Negative `cycleCount` is treated as 0.
 */
class PollScheduler(private val baseIntervalMs: Long = DEFAULT_BASE_INTERVAL_MS) {

    init {
        require(baseIntervalMs > 0L) { "baseIntervalMs must be positive" }
    }

    fun nextIntervalMs(cycleCount: Int, pendingDtcCount: Int): Long {
        if (pendingDtcCount > 0) return URGENT_INTERVAL_MS
        val doublings = cycleCount.coerceIn(0, MAX_DOUBLINGS)
        return (baseIntervalMs shl doublings).coerceAtMost(MAX_INTERVAL_MS)
    }

    companion object {
        const val DEFAULT_BASE_INTERVAL_MS = 1_000L
        const val URGENT_INTERVAL_MS = 500L
        const val MAX_INTERVAL_MS = 5_000L

        /** Caps the shift so large cycle counts cannot overflow; 2^16 * 1 s is already far above the cap. */
        private const val MAX_DOUBLINGS = 16
    }
}
