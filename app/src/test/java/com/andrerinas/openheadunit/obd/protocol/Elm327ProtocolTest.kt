package com.andrerinas.openheadunit.obd.protocol

import com.andrerinas.openheadunit.obd.ConnectionState
import com.andrerinas.openheadunit.obd.ObdError
import com.andrerinas.openheadunit.obd.ObdError.Code
import com.andrerinas.openheadunit.obd.ObdSample
import com.andrerinas.openheadunit.obd.ObdTransport
import com.andrerinas.openheadunit.obd.TransportResult
import com.andrerinas.openheadunit.obd.pids.ObdPid
import com.google.common.truth.Truth.assertThat
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Test

class Elm327ProtocolTest {

    private val started = mutableListOf<Elm327Protocol>()

    @After
    fun tearDown() {
        started.forEach { it.stop() }
    }

    @Test
    fun startPollsAndEmitsRpmSample() {
        val harness = harness(FakeObdTransport())

        harness.protocol.start()

        assertThat(awaitCondition { harness.samples.isNotEmpty() }).isTrue()
        val rpm = harness.samples.first().pids[ObdPid.RPM]
        assertThat(rpm).isNotNull()
        assertThat(rpm!!).isWithin(0.01).of(1950.0)
        assertThat(harness.states.first().first).isEqualTo(ConnectionState.CONNECTING)
        harness.protocol.stop()
    }

    @Test
    fun connectionLossReportsErrorThenRecoversThroughRetry() {
        val transport = FakeObdTransport().apply {
            failNextPollWith = ObdError(Code.CONNECTION_LOST, "Connection to the ELM327 dropped", "Retrying automatically")
        }
        val harness = harness(transport)

        harness.protocol.start()

        assertThat(awaitCondition(timeoutMs = 10_000) { harness.states.any { it.first == ConnectionState.POLLING } }).isTrue()
        val errorIndex = harness.states.indexOfFirst { it.first == ConnectionState.ERROR }
        assertThat(errorIndex).isAtLeast(0)
        assertThat(harness.states[errorIndex].second?.code).isEqualTo(Code.CONNECTION_LOST)
        assertThat(harness.states.indexOfLast { it.first == ConnectionState.POLLING }).isGreaterThan(errorIndex)
        assertThat(transport.connectCalls.get()).isAtLeast(2)
        assertThat(harness.protocol.isRunning).isTrue()
        harness.protocol.stop()
    }

    @Test
    fun stopHaltsPollingAndSilencesTheWorker() {
        val transport = FakeObdTransport()
        val harness = harness(transport)
        harness.protocol.start()
        assertThat(awaitCondition { harness.samples.isNotEmpty() }).isTrue()

        harness.protocol.stop()

        assertThat(harness.protocol.isRunning).isFalse()
        assertThat(transport.isConnected).isFalse()
        Thread.sleep(200) // let an in-flight exchange observe the disconnect
        val commandsAtStop = transport.sentCommands.size
        Thread.sleep(1_500)
        assertThat(transport.sentCommands.size).isEqualTo(commandsAtStop)
        assertThat(harness.states.last().first).isEqualTo(ConnectionState.DISCONNECTED)
    }

    @Test
    fun startAndStopAreIdempotent() {
        val harness = harness(FakeObdTransport())

        harness.protocol.start()
        harness.protocol.start()
        assertThat(harness.states.count { it.first == ConnectionState.CONNECTING }).isEqualTo(1)
        assertThat(awaitCondition { harness.samples.isNotEmpty() }).isTrue()

        harness.protocol.stop()
        harness.protocol.stop()
        assertThat(harness.protocol.isRunning).isFalse()
    }

    @Test
    fun stuckStateReportsErrorAndStopsRetrying() {
        val transport = FakeObdTransport().apply {
            connectError = ObdError(Code.ADAPTER_NOT_FOUND, "No ELM327 adapter found", "Pair the adapter and retry")
        }
        val harness = harness(transport)

        harness.protocol.start()

        assertThat(awaitCondition { harness.states.any { it.first == ConnectionState.ERROR } }).isTrue()
        assertThat(harness.protocol.isRunning).isFalse()
        assertThat(harness.states.last().second?.code).isEqualTo(Code.ADAPTER_NOT_FOUND)
        Thread.sleep(1_200)
        assertThat(transport.connectCalls.get()).isEqualTo(1)
    }

    private fun harness(transport: ObdTransport): Harness {
        val harness = Harness(transport)
        started += harness.protocol
        return harness
    }

    private class Harness(transport: ObdTransport) {
        val samples = CopyOnWriteArrayList<ObdSample>()
        val states = CopyOnWriteArrayList<Pair<ConnectionState, ObdError?>>()
        val protocol = Elm327Protocol(
            transport = transport,
            onSample = { sample -> samples.add(sample) },
            onState = { state, error -> states.add(state to error) },
        )
    }

    /** Scripted adapter: AT commands answer "OK", PIDs answer canned payloads. */
    private class FakeObdTransport : ObdTransport {
        override val kind: ObdTransport.Kind = ObdTransport.Kind.TCP

        @Volatile
        private var connected = false

        override val isConnected: Boolean
            get() = connected

        @Volatile
        var connectError: ObdError? = null

        @Volatile
        var failNextPollWith: ObdError? = null

        val connectCalls = AtomicInteger()
        val sentCommands = CopyOnWriteArrayList<String>()

        override fun connect(): ObdError? {
            connectCalls.incrementAndGet()
            val error = connectError
            if (error == null) connected = true
            return error
        }

        override fun disconnect() {
            connected = false
        }

        override fun send(command: String): TransportResult {
            if (!connected) {
                return TransportResult.Err(ObdError(Code.TRANSPORT_CLOSED, "Adapter link is closed", "Reconnecting automatically"))
            }
            sentCommands.add(command)
            if (!command.startsWith("AT")) {
                failNextPollWith?.let {
                    failNextPollWith = null
                    return TransportResult.Err(it)
                }
            }
            return TransportResult.Ok(respond(command))
        }

        override fun release() {
            connected = false
        }

        private fun respond(command: String): String = when {
            command.startsWith("AT") -> "OK"
            command == "010C" -> "41 0C 1E 78" // RPM: (0x1E * 256 + 0x78) / 4 = 1950
            command == Elm327Init.PENDING_DTC_REQUEST -> "47 C1 71"
            else -> "NO DATA"
        }
    }

    private fun awaitCondition(timeoutMs: Long = 5_000L, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(20)
        }
        return condition()
    }
}
