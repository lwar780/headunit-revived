package com.andrerinas.openheadunit.obd.protocol

import com.andrerinas.openheadunit.obd.ConnectionState
import com.andrerinas.openheadunit.obd.ObdError
import com.andrerinas.openheadunit.obd.ObdError.Code
import com.andrerinas.openheadunit.obd.ObdSample
import com.andrerinas.openheadunit.obd.ObdTransport
import com.andrerinas.openheadunit.obd.TransportResult
import com.andrerinas.openheadunit.obd.pids.ObdPidDecoder
import java.util.concurrent.atomic.AtomicBoolean

/**
 * ELM327 poll loop with self-restoration. Runs on one dedicated worker thread ("obd-poll").
 *
 * Failure policy:
 * - Stuck states (ADAPTER_NOT_FOUND, BLE_UNAVAILABLE, PERMISSION_DENIED) are reported as ERROR
 *   and polling halts; the user has to act, then the caller calls [start] again.
 * - Every other failure is reported as ERROR and retried forever with exponential backoff
 *   (1 s, 2 s, 4 s, ... capped at 30 s): reconnect, re-run the init sequence (up to 3 attempts),
 *   then resume polling. Only [stop] ends the retries.
 *
 * Threading: [start] and [stop] may be called from any thread. All transport I/O and sleeping
 * happen on the worker thread. [onSample] and [onState] are invoked on the worker thread, except
 * the CONNECTING report from [start] and the DISCONNECTED report from [stop], which run on the
 * caller's thread. Callback exceptions are contained and never kill the worker.
 */
class Elm327Protocol(
    private val transport: ObdTransport,
    private val onSample: (ObdSample) -> Unit,
    private val onState: (ConnectionState, ObdError?) -> Unit,
) {
    private val decoder = ObdPidDecoder()
    private val scheduler = PollScheduler()
    private val running = AtomicBoolean(false)
    private val lifecycleLock = Any()

    @Volatile
    private var worker: Thread? = null

    /** True from [start] until [stop] or a stuck-state failure. */
    val isRunning: Boolean
        get() = running.get()

    /** Starts the poller. Idempotent: a second call while running does nothing. */
    fun start() {
        synchronized(lifecycleLock) {
            if (!running.compareAndSet(false, true)) return
            val thread = Thread({ runWorker() }, WORKER_NAME)
            thread.isDaemon = true
            worker = thread
            report(ConnectionState.CONNECTING, null)
            thread.start()
        }
    }

    /** Stops the poller and disconnects the transport. Idempotent. Does not block on the worker. */
    fun stop() {
        synchronized(lifecycleLock) {
            if (!running.compareAndSet(true, false)) return
            worker?.interrupt()
            runCatching { transport.disconnect() }
        }
        report(ConnectionState.DISCONNECTED, null)
    }

    private fun runWorker() {
        val me = Thread.currentThread()
        try {
            workerLoop(me)
        } catch (t: Throwable) {
            retire(me, ObdError(Code.GARBAGE_RESPONSE, "Internal error in the OBD poller", "Restart the OBD service"))
        }
    }

    private fun workerLoop(me: Thread) {
        var backoffMs = BACKOFF_INITIAL_MS
        var reconnecting = false
        while (isActive(me)) {
            if (reconnecting) report(ConnectionState.CONNECTING, null)
            reconnecting = true

            val linkError = establishLink(me)
            if (!isActive(me)) return
            if (linkError != null) {
                if (linkError.isStuck()) {
                    retire(me, linkError)
                    return
                }
                report(ConnectionState.ERROR, linkError)
                dropLink()
                if (!sleepFor(me, backoffMs)) return
                backoffMs = nextBackoff(backoffMs)
                continue
            }

            report(ConnectionState.CONNECTED, null)
            backoffMs = BACKOFF_INITIAL_MS
            val failure = pollUntilFailure(me) ?: return
            if (failure.isStuck()) {
                retire(me, failure)
                return
            }
            report(ConnectionState.ERROR, failure)
            dropLink()
            if (!sleepFor(me, backoffMs)) return
            backoffMs = nextBackoff(backoffMs)
        }
    }

    /** Connects and runs the init sequence. Returns null on success (or when stopped meanwhile). */
    private fun establishLink(me: Thread): ObdError? {
        val connectError = runCatching { transport.connect() }.getOrElse {
            ObdError(Code.CONNECTION_LOST, "Cannot reach the ELM327 adapter", "Retrying automatically")
        }
        if (connectError != null) return connectError

        for (attempt in 1..MAX_INIT_ATTEMPTS) {
            val initError = runInitSequence()
            if (initError == null) return null
            if (initError.isStuck()) return initError
            if (attempt < MAX_INIT_ATTEMPTS && !sleepFor(me, INIT_RETRY_DELAY_MS)) return null
        }
        return ObdError(
            Code.INIT_FAILED,
            "ELM327 did not accept its setup commands after $MAX_INIT_ATTEMPTS attempts",
            "Retrying automatically. If this persists, power-cycle the adapter",
        )
    }

    /** Lenient: only transport-level errors fail the sequence. Returns null on success. */
    private fun runInitSequence(): ObdError? {
        for (command in Elm327Init.initSequence) {
            val result = sendSafely(command)
            if (result is TransportResult.Err) return result.error
        }
        return null
    }

    /**
     * Polls until a failure occurs or the poller is stopped.
     * Returns the failure, or null when stopped.
     */
    private fun pollUntilFailure(me: Thread): ObdError? {
        var cycle = 0
        var idleCycles = 0
        var pendingDtc: List<String> = emptyList()
        var announcedPolling = false

        while (isActive(me)) {
            cycle++
            val outcome = runCatching { pollCycle(cycle, pendingDtc) }
            if (!isActive(me)) return null

            if (outcome.isFailure) {
                report(
                    ConnectionState.ERROR,
                    ObdError(Code.GARBAGE_RESPONSE, "Unexpected error while polling the ELM327", "Retrying in a moment"),
                )
                announcedPolling = false
                if (!sleepFor(me, UNEXPECTED_ERROR_DELAY_MS)) return null
                continue
            }

            when (val result = outcome.getOrThrow()) {
                is CycleResult.Failed -> return result.error
                is CycleResult.Completed -> {
                    pendingDtc = result.pendingDtc
                    if (result.sampled) {
                        idleCycles = 0
                        if (!announcedPolling) {
                            announcedPolling = true
                            report(ConnectionState.POLLING, null)
                        }
                    } else {
                        idleCycles++
                        if (idleCycles >= GARBAGE_IDLE_CYCLES) {
                            return ObdError(
                                Code.GARBAGE_RESPONSE,
                                "ELM327 returned no readable data for $idleCycles polls in a row",
                                "Re-initialising the adapter automatically",
                            )
                        }
                    }
                    if (!sleepFor(me, scheduler.nextIntervalMs(idleCycles, pendingDtc.size))) return null
                }
            }
        }
        return null
    }

    /** One poll cycle: PID requests, merged decode, optional sample emission. */
    private fun pollCycle(cycle: Int, carriedDtc: List<String>): CycleResult {
        val merged = LinkedHashMap<String, Double>()
        var pendingDtc = carriedDtc

        for (command in Elm327Init.pollCycle) {
            decodeInto(command, merged)?.let { return CycleResult.Failed(it) }
        }
        if (cycle % MONITOR_STATUS_EVERY == 0) {
            decodeInto(Elm327Init.MONITOR_STATUS, merged)?.let { return CycleResult.Failed(it) }
        }
        if (cycle % PENDING_DTC_EVERY == 0) {
            when (val result = sendSafely(Elm327Init.PENDING_DTC_REQUEST)) {
                is TransportResult.Err -> return CycleResult.Failed(result.error)
                is TransportResult.Ok -> result.response?.let { pendingDtc = decoder.decodePendingDtc(it) }
            }
        }

        val sampled = merged.isNotEmpty() && running.get()
        if (sampled) {
            onSample(ObdSample(System.currentTimeMillis(), merged.toMap(), pendingDtc))
        }
        return CycleResult.Completed(pendingDtc, sampled)
    }

    /** Sends one PID request and merges its decoded values. Returns the transport error, if any. */
    private fun decodeInto(command: String, into: MutableMap<String, Double>): ObdError? =
        when (val result = sendSafely(command)) {
            is TransportResult.Err -> result.error
            is TransportResult.Ok -> {
                result.response?.let { into.putAll(decoder.decodeMode01(it)) }
                null
            }
        }

    /** Transport calls are wrapped so that an unexpected throw becomes a transient link error. */
    private fun sendSafely(command: String): TransportResult =
        runCatching { transport.send(command) }.getOrElse {
            TransportResult.Err(ObdError(Code.TRANSPORT_CLOSED, "Adapter exchange failed unexpectedly", "Reconnecting automatically"))
        }

    /**
     * Moves the worker to a terminal state: marks it stopped, disconnects, and reports the error.
     * No-op if [stop] already ended this worker.
     */
    private fun retire(me: Thread, error: ObdError) {
        synchronized(lifecycleLock) {
            if (worker !== me || !running.compareAndSet(true, false)) return
        }
        runCatching { transport.disconnect() }
        report(ConnectionState.ERROR, error)
    }

    private fun dropLink() {
        runCatching { transport.disconnect() }
    }

    /** True while this thread is still the current, running worker. */
    private fun isActive(me: Thread): Boolean = running.get() && worker === me

    /** Sleeps on the worker thread. Returns false if the poller was stopped meanwhile. */
    private fun sleepFor(me: Thread, ms: Long): Boolean =
        try {
            Thread.sleep(ms)
            isActive(me)
        } catch (e: InterruptedException) {
            isActive(me)
        }

    /** A UI callback must never kill the poller, so callback failures are contained here. */
    private fun report(state: ConnectionState, error: ObdError?) {
        runCatching { onState(state, error) }
    }

    private fun ObdError.isStuck(): Boolean =
        code == Code.ADAPTER_NOT_FOUND || code == Code.BLE_UNAVAILABLE || code == Code.PERMISSION_DENIED

    private sealed interface CycleResult {
        data class Failed(val error: ObdError) : CycleResult
        data class Completed(val pendingDtc: List<String>, val sampled: Boolean) : CycleResult
    }

    private companion object {
        const val WORKER_NAME = "obd-poll"
        const val BACKOFF_INITIAL_MS = 1_000L
        const val BACKOFF_MAX_MS = 30_000L
        const val MAX_INIT_ATTEMPTS = 3
        const val INIT_RETRY_DELAY_MS = 500L
        const val UNEXPECTED_ERROR_DELAY_MS = 1_000L
        const val GARBAGE_IDLE_CYCLES = 3
        const val MONITOR_STATUS_EVERY = 10
        const val PENDING_DTC_EVERY = 5

        fun nextBackoff(ms: Long): Long = minOf(ms * 2, BACKOFF_MAX_MS)
    }
}
