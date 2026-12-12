package com.andrerinas.openheadunit.obd.alerts

import android.util.Log
import com.andrerinas.openheadunit.obd.AlertSink
import com.andrerinas.openheadunit.obd.HealthSignal
import com.andrerinas.openheadunit.obd.Severity
import java.util.EnumMap

/**
 * Keeps analyzer output from repeating itself.
 *
 * For each signal id the engine remembers the severity it last delivered and when each severity was last
 * delivered. A signal is delivered when it is the first for its id, when it escalates past the last delivered
 * severity (CRITICAL > WARNING > WATCH > INFO; the cooldown never holds an escalation back), or when the same
 * (id, severity) pair has been quiet for at least [cooldownMs]. Everything else is a repeat and is dropped.
 *
 * [active] holds the last delivered signal per id, for ObdState to show. Thread-safe. Never throws: a failing
 * [AlertSink] is logged and the rest of the batch is still processed.
 */
class AlertEngine(
    private val sink: AlertSink,
    private val cooldownMs: Long = 10 * 60 * 1000L,
) {
    /** What was delivered for one id. Pruned once every delivery for it is older than [cooldownMs]. */
    private class IdRecord(var lastSeverity: Severity, var lastDeliveredAt: Long) {
        val deliveredAt = EnumMap<Severity, Long>(Severity::class.java)
    }

    private val lock = Any()
    private val records = HashMap<String, IdRecord>()
    private val activeList = ArrayList<HealthSignal>()

    /** Last delivered signal per id, newest first, at most [MAX_ACTIVE] entries. */
    val active: List<HealthSignal>
        get() = synchronized(lock) { activeList.toList() }

    /** Delivers the signals that survive the dedup rules, in the order given. */
    fun process(signals: List<HealthSignal>) {
        if (signals.isEmpty()) return
        val now = System.currentTimeMillis()
        synchronized(lock) {
            records.values.removeAll { now - it.lastDeliveredAt >= cooldownMs }
        }
        for (signal in signals) {
            runCatching<Unit> {
                if (admit(signal, now)) sink.emit(signal)
            }.onFailure { warn("Alert '${signal.id}' was not delivered", it) }
        }
    }

    /** Decides whether [signal] is delivered, and records the decision when it is. */
    private fun admit(signal: HealthSignal, now: Long): Boolean = synchronized(lock) {
        val record = records[signal.id]
        if (record != null && isRepeat(signal, record, now)) return@synchronized false
        val current = record ?: IdRecord(signal.severity, now).also { records[signal.id] = it }
        current.lastSeverity = signal.severity
        current.lastDeliveredAt = now
        current.deliveredAt[signal.severity] = now
        recordActive(signal)
        true
    }

    /** A same-or-lower severity whose own severity was delivered within the cooldown. Escalations never repeat. */
    private fun isRepeat(signal: HealthSignal, record: IdRecord, now: Long): Boolean {
        if (rank(signal.severity) > rank(record.lastSeverity)) return false
        val lastSame = record.deliveredAt[signal.severity] ?: return false
        return now - lastSame < cooldownMs
    }

    private fun recordActive(signal: HealthSignal) {
        activeList.removeAll { it.id == signal.id }
        activeList.add(0, signal)
        while (activeList.size > MAX_ACTIVE) activeList.removeAt(activeList.lastIndex)
    }

    private fun rank(severity: Severity): Int = when (severity) {
        Severity.INFO -> 0
        Severity.WATCH -> 1
        Severity.WARNING -> 2
        Severity.CRITICAL -> 3
    }

    private fun warn(message: String, error: Throwable) {
        try {
            Log.w(TAG, message, error)
        } catch (_: RuntimeException) {
            // Pure JVM unit tests: android.util.Log is not mocked there. Logging must never throw.
        }
    }

    companion object {
        /** Upper bound on [active]. The oldest id drops off first. */
        const val MAX_ACTIVE = 50

        private const val TAG = "ObdAlerts"
    }
}
