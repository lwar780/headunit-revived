package com.andrerinas.openheadunit.obd.alerts

import com.andrerinas.openheadunit.obd.AlertSink
import com.andrerinas.openheadunit.obd.HealthSignal
import com.andrerinas.openheadunit.obd.Severity
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AlertEngineTest {

    /** Records every delivered signal, in delivery order. */
    private class RecordingSink : AlertSink {
        private val delivered = ArrayList<HealthSignal>()

        override fun emit(signal: HealthSignal) {
            synchronized(delivered) { delivered.add(signal) }
        }

        fun ids(): List<String> = synchronized(delivered) { delivered.map { it.id } }

        fun severities(): List<Severity> = synchronized(delivered) { delivered.map { it.severity } }
    }

    private class FailingSink : AlertSink {
        override fun emit(signal: HealthSignal) {
            throw IllegalStateException("notification service unavailable")
        }
    }

    private fun signal(id: String, severity: Severity = Severity.WARNING) =
        HealthSignal(id = id, title = "Fix $id", detail = "detail for $id", severity = severity)

    @Test
    fun firstSignalIsDelivered() {
        val sink = RecordingSink()
        val engine = AlertEngine(sink, cooldownMs = 60_000L)

        engine.process(listOf(signal("alternator.battery")))

        assertThat(sink.ids()).containsExactly("alternator.battery")
    }

    @Test
    fun immediateRepeatIsSuppressed() {
        val sink = RecordingSink()
        val engine = AlertEngine(sink, cooldownMs = 60_000L)

        engine.process(listOf(signal("alternator.battery")))
        engine.process(listOf(signal("alternator.battery")))

        assertThat(sink.ids()).containsExactly("alternator.battery")
    }

    @Test
    fun repeatIsDeliveredAgainAfterCooldown() {
        val sink = RecordingSink()
        val engine = AlertEngine(sink, cooldownMs = 50L)

        engine.process(listOf(signal("oil.life")))
        Thread.sleep(100)
        engine.process(listOf(signal("oil.life")))

        assertThat(sink.ids()).containsExactly("oil.life", "oil.life").inOrder()
    }

    @Test
    fun escalationIsDeliveredImmediately() {
        val sink = RecordingSink()
        val engine = AlertEngine(sink, cooldownMs = 60_000L)

        engine.process(listOf(signal("o2.catalyst", Severity.WATCH)))
        engine.process(listOf(signal("o2.catalyst", Severity.WARNING)))
        engine.process(listOf(signal("o2.catalyst", Severity.CRITICAL)))

        assertThat(sink.severities())
            .containsExactly(Severity.WATCH, Severity.WARNING, Severity.CRITICAL)
            .inOrder()
    }

    @Test
    fun escalationBackToARecentSeverityIsNotSuppressed() {
        val sink = RecordingSink()
        val engine = AlertEngine(sink, cooldownMs = 60_000L)

        engine.process(listOf(signal("dtc.premonitor", Severity.CRITICAL)))
        engine.process(listOf(signal("dtc.premonitor", Severity.WARNING)))
        engine.process(listOf(signal("dtc.premonitor", Severity.CRITICAL)))
        engine.process(listOf(signal("dtc.premonitor", Severity.WARNING)))

        // The second WARNING is a repeat of the WARNING bucket and is dropped; the CRITICAL escalation is not.
        assertThat(sink.severities())
            .containsExactly(Severity.CRITICAL, Severity.WARNING, Severity.CRITICAL)
            .inOrder()
    }

    @Test
    fun activeKeepsOneNewestFirstEntryPerId() {
        val engine = AlertEngine(RecordingSink(), cooldownMs = 60_000L)

        engine.process(listOf(signal("a"), signal("b")))
        engine.process(listOf(signal("a", Severity.CRITICAL)))

        assertThat(engine.active.map { it.id }).containsExactly("a", "b").inOrder()
        assertThat(engine.active.first().severity).isEqualTo(Severity.CRITICAL)
    }

    @Test
    fun activeIsBoundedAndNewestFirst() {
        val engine = AlertEngine(RecordingSink(), cooldownMs = 60_000L)
        val total = AlertEngine.MAX_ACTIVE + 10

        for (i in 0 until total) {
            engine.process(listOf(signal("signal.$i")))
        }

        val active = engine.active
        assertThat(active).hasSize(AlertEngine.MAX_ACTIVE)
        assertThat(active.first().id).isEqualTo("signal.${total - 1}")
        assertThat(active.last().id).isEqualTo("signal.10")
    }

    @Test
    fun sinkFailureIsContainedAndLaterSignalsStillProcess() {
        val engine = AlertEngine(FailingSink(), cooldownMs = 60_000L)

        engine.process(listOf(signal("a"), signal("b")))

        assertThat(engine.active.map { it.id }).containsExactly("b", "a").inOrder()
    }
}
