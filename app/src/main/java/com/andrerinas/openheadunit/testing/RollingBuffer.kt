package com.andrerinas.openheadunit.testing

import java.util.LinkedList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Thread-safe rolling ring buffer that retains the most recent N minutes of
 * [SessionFrame]s, evicting oldest frames when the byte budget is exceeded.
 *
 * Design: [LinkedList] guarded by a lock (minSdk-16 safe; ConcurrentLinkedDeque
 * requires API 21) with atomic size tracking.
 * Write path (HandlerThread) adds to tail; eviction removes from head.
 * Read path (flush) drains the entire list atomically.
 *
 * @param maxBytes Maximum buffer size in bytes. Default 1MB (≈8 min at 2.1 KB/s).
 * @param maxAgeMs Maximum frame age in milliseconds. Default 5 min (300,000 ms).
 */
class RollingBuffer(
    private val maxBytes: Int = 1_048_576,
    private val maxAgeMs: Long = 300_000L
) {
    private val frames = LinkedList<SessionFrame>()
    private val lock = Any()
    private val currentSizeBytes = AtomicInteger(0)
    private val frameCount = AtomicLong(0)

    /**
     * Add a frame to the buffer. Evicts oldest frames if size or age exceeded.
     */
    fun write(frame: SessionFrame) {
        synchronized(lock) {
            frames.addLast(frame)
            currentSizeBytes.addAndGet(frame.estimatedSize)
            frameCount.incrementAndGet()

            // Evict by age
            val cutoff = frame.timestampMs - maxAgeMs
            while (true) {
                val oldest = frames.firstOrNull() ?: break
                if (oldest.timestampMs < cutoff) {
                    frames.removeFirst()
                    currentSizeBytes.addAndGet(-oldest.estimatedSize)
                } else {
                    break
                }
            }

            // Evict by size
            while (currentSizeBytes.get() > maxBytes) {
                val removed = frames.removeFirstOrNull() ?: break
                currentSizeBytes.addAndGet(-removed.estimatedSize)
            }
        }
    }

    /**
     * Drain all buffered frames in order. Resets the buffer.
     * Returns frames sorted by timestamp (insertion order).
     */
    fun flush(): List<SessionFrame> {
        synchronized(lock) {
            val result = ArrayList(frames)
            frames.clear()
            currentSizeBytes.set(0)
            return result
        }
    }

    /** Current estimated memory usage in bytes. */
    fun estimatedSizeBytes(): Int = currentSizeBytes.get().coerceAtLeast(0)

    /** Number of frames currently in the buffer. */
    fun size(): Int = synchronized(lock) { frames.size }

    /** True if no frames are buffered. */
    fun isEmpty(): Boolean = synchronized(lock) { frames.isEmpty() }

    /** Discard all frames without returning them. */
    fun clear() {
        synchronized(lock) {
            frames.clear()
            currentSizeBytes.set(0)
        }
    }
}
