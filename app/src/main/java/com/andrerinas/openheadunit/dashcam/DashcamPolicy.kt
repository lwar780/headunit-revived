package com.andrerinas.openheadunit.dashcam

/** A completed recording segment on disk. */
data class StoredClip(val path: String, val sizeBytes: Long, val completedAtMs: Long)

/**
 * Pure rules for the optional dashcam. No Android types, so every decision here is unit-tested.
 *
 * The camera is only open while the driver has recording on; everything in this file exists to
 * keep that window small and the storage bounded.
 */
object DashcamPolicy {
    /** Rolling windows the settings offer, in seconds. */
    val WINDOW_CHOICES_SECONDS = intArrayOf(10, 20, 30, 60)

    /** One file per segment; rotating this often bounds the loss window. */
    const val SEGMENT_SECONDS = 10

    const val DEFAULT_WINDOW_SECONDS = 20
    const val DEFAULT_POST_SECONDS = 15
    const val MAX_POST_SECONDS = 60

    /** Jolt that counts as a bump, in g above normal gravity. */
    const val BUMP_THRESHOLD_G = 2.2f
    const val BUMP_DEBOUNCE_MS = 3_000L

    /** Stop recording above this battery temperature (tenths of a degree C). */
    const val THERMAL_LIMIT_TENTHS_C = 450

    const val RING_MAX_BYTES = 1_000L * 1024 * 1024
    const val EVENTS_MAX_BYTES = 2_000L * 1024 * 1024

    fun clampWindow(seconds: Int?): Int =
        WINDOW_CHOICES_SECONDS.firstOrNull { it == seconds } ?: DEFAULT_WINDOW_SECONDS

    fun clampPost(seconds: Int?): Int = (seconds ?: DEFAULT_POST_SECONDS).coerceIn(0, MAX_POST_SECONDS)

    /** Segments to keep so the pre-roll covers [windowSeconds]; at least one. */
    fun segmentsForWindow(windowSeconds: Int, segmentSeconds: Int = SEGMENT_SECONDS): Int =
        (clampWindow(windowSeconds) + segmentSeconds - 1) / segmentSeconds

    /** Recording stays off while the battery is hot, so the head unit never cooks itself. */
    fun shouldRecord(batteryTempTenthsC: Int?): Boolean =
        batteryTempTenthsC == null || batteryTempTenthsC < THERMAL_LIMIT_TENTHS_C

    /** Oldest-first paths to delete until the total fits [maxBytes]. */
    fun overBudget(files: List<StoredClip>, maxBytes: Long): List<String> {
        var total = files.sumOf { it.sizeBytes }
        if (total <= maxBytes) return emptyList()
        val doomed = ArrayList<String>()
        for (clip in files.sortedBy { it.completedAtMs }) {
            if (total <= maxBytes) break
            doomed += clip.path
            total -= clip.sizeBytes
        }
        return doomed
    }
}
