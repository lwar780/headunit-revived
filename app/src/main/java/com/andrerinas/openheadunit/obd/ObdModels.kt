package com.andrerinas.openheadunit.obd

/**
 * Shared contracts for the OBD smart-car layer. Every slice codes against this file;
 * it is the single source of truth. Do not change signatures here without updating
 * every consumer.
 *
 * Principles encoded in these contracts (hard requirements):
 * 1. Reliability: failures are values, not exceptions. Every failure crosses slice
 *    boundaries as [ObdError] carrying a user-actionable `message` + `recovery`.
 *    Raw exceptions must never propagate across slice boundaries or to the UI.
 * 2. Self-restoration: transient failures (connection lost, garbage response,
 *    failed init) get automatic retry with backoff and re-init. The system must
 *    return to a working state on its own when it can; only genuinely stuck states
 *    (adapter absent, permission denied, BT off) surface an actionable error.
 * 3. Responsiveness: no blocking I/O on the main thread, ever. UI reads [ObdState]
 *    only; UI never touches transports. All polling runs on a worker thread.
 * 4. Bounded memory: sample history is capped ([ObdState.MAX_HISTORY_SAMPLES]).
 *    Unbounded growth is forbidden.
 */

enum class Severity { INFO, WATCH, WARNING, CRITICAL }

/** One actionable health insight. `title` must be the actionable sentence itself. */
data class HealthSignal(
    val id: String,
    val title: String,
    val detail: String = "",
    val severity: Severity,
    val timestamp: Long = System.currentTimeMillis(),
    val metric: Double? = null,
    val unit: String? = null,
)

/** One decoded poll cycle. `pids` keys are [ObdPid] constants. */
data class ObdSample(
    val timestamp: Long,
    val pids: Map<String, Double>,
    val dtcPending: List<String> = emptyList(),
)

/**
 * Actionable failure. `message` describes what happened in plain language;
 * `recovery` says what the user can do or what the system is already retrying.
 */
data class ObdError(
    val code: Code,
    val message: String,
    val recovery: String,
) {
    enum class Code {
        ADAPTER_NOT_FOUND,
        CONNECTION_LOST,
        INIT_FAILED,
        GARBAGE_RESPONSE,
        PID_UNSUPPORTED,
        BLE_UNAVAILABLE,
        PERMISSION_DENIED,
        TRANSPORT_CLOSED,
    }
}

/** Result of a single transport exchange. Ok.response is null for commands without reply. */
sealed interface TransportResult {
    data class Ok(val response: String?) : TransportResult
    data class Err(val error: ObdError) : TransportResult
}

/** Byte-level adapter link. Implementations: BLE GATT and WiFi/TCP (ELM327). */
interface ObdTransport {
    enum class Kind { BLE, TCP }

    val kind: Kind
    val isConnected: Boolean

    /** Null means connected. Non-null ObdError means the user must act or the system retries. */
    fun connect(): ObdError?

    fun disconnect()

    /** Send one AT/PID command; blocks until response or timeout. Never call on main thread. */
    fun send(command: String): TransportResult

    /** Permanent teardown; releases sockets/GATT resources. Idempotent. */
    fun release()
}

/** Trend-based analyzer. Pure function of bounded history; no I/O, no Android APIs. */
interface HealthAnalyzer {
    /** Stable identifier, e.g. "alternator.battery". Used for alert dedup. */
    val id: String

    /** Empty list means "healthy, nothing to say". Never throw; degrade gracefully. */
    fun analyze(history: List<ObdSample>): List<HealthSignal>
}

/** Where alerts go (notification layer in slice C). Implementations must be thread-safe. */
interface AlertSink {
    fun emit(signal: HealthSignal)
}

enum class ConnectionState { DISCONNECTED, CONNECTING, CONNECTED, POLLING, ERROR }

/**
 * Single observable app state. Writers: ObdService (slice C) only. Readers: UI (slice D).
 * Listeners are invoked synchronously on the notifying thread; UI listeners must hop
 * to the main thread themselves.
 */
object ObdState {
    const val MAX_HISTORY_SAMPLES = 600

    private val listeners = mutableListOf<Listener>()

    @Volatile var latestSample: ObdSample? = null
        private set
    @Volatile var activeSignals: List<HealthSignal> = emptyList()
        private set
    @Volatile var connection: ConnectionState = ConnectionState.DISCONNECTED
        private set
    @Volatile var lastError: ObdError? = null
        private set

    /** Null sample/signals/connection mean "leave unchanged"; a null error clears the last error.
     * Trims history to MAX_HISTORY_SAMPLES. */
    fun update(sample: ObdSample?, signals: List<HealthSignal>?, connection: ConnectionState?, error: ObdError?) {
        synchronized(listeners) {
            if (sample != null) {
                latestSample = sample
            }
            if (signals != null) activeSignals = signals
            if (connection != null) this.connection = connection
            lastError = error
            val snapshot = listeners.toList()
            for (l in snapshot) {
                runCatching { l.onObdStateChanged() }
            }
        }
    }

    fun addListener(listener: Listener) {
        synchronized(listeners) { listeners.add(listener) }
    }

    fun removeListener(listener: Listener) {
        synchronized(listeners) { listeners.remove(listener) }
    }

    interface Listener {
        fun onObdStateChanged()
    }
}