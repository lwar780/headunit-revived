package com.andrerinas.openheadunit.obd.analytics

import com.andrerinas.openheadunit.obd.ObdSample
import com.andrerinas.openheadunit.obd.Severity
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class DtcPreMonitorAnalyzerTest {

    private val analyzer = DtcPreMonitorAnalyzer()

    private fun sample(dtc: List<String> = emptyList()): ObdSample =
        ObdSample(timestamp = 0L, pids = emptyMap(), dtcPending = dtc)

    @Test
    fun persistentPendingCode_inRecentWindow_warns() {
        // 5 of the last 20 samples carry P0171.
        val history = List(15) { sample() } +
            List(5) { sample(listOf("P0171")) }

        val signals = analyzer.analyze(history)

        assertThat(signals).hasSize(1)
        val s = signals.single()
        assertThat(s.id).isEqualTo("dtc.premonitor")
        assertThat(s.title).isEqualTo(
            "Pending code(s) P0171 appearing — check soon before the light comes on",
        )
        assertThat(s.severity).isEqualTo(Severity.WARNING)
        assertThat(s.detail).contains("P0171")
        assertThat(s.metric).isWithin(1e-6).of(5.0)
    }

    @Test
    fun newCode_appearingTwiceAfterCleanBaseline_watches() {
        // 28 clean samples, then P0420 in the last 2 (older baseline = first 10 samples).
        val history = List(28) { sample() } + List(2) { sample(listOf("P0420")) }

        val signals = analyzer.analyze(history)

        assertThat(signals).hasSize(1)
        val s = signals.single()
        assertThat(s.title).isEqualTo(
            "New pending code(s) P0420 — monitor before it turns into a warning light",
        )
        assertThat(s.severity).isEqualTo(Severity.WATCH)
        assertThat(s.detail).contains("P0420")
    }

    @Test
    fun singleBlip_isNotAnAlert() {
        // One reading of P0420 is a single reading, not a trend (V3).
        val history = List(29) { sample() } + sample(listOf("P0420"))

        assertThat(analyzer.analyze(history)).isEmpty()
    }

    @Test
    fun codeOnlyInOlderHistory_andNowGone_emitsNothing() {
        val history = List(10) { sample(listOf("P0171")) } + List(20) { sample() }

        assertThat(analyzer.analyze(history)).isEmpty()
    }

    @Test
    fun noPendingCodes_emitsNothing() {
        assertThat(analyzer.analyze(List(30) { sample() })).isEmpty()
    }

    @Test
    fun shortHistory_belowMinSamples_emitsNothing() {
        val history = List(9) { sample(listOf("P0171")) }

        assertThat(analyzer.analyze(history)).isEmpty()
    }

    @Test
    fun newCode_withoutOlderBaseline_isNotReported() {
        // 15 samples total: recent window is 15 and there is no older baseline, so no WATCH.
        val history = List(13) { sample() } + List(2) { sample(listOf("P0420")) }

        assertThat(analyzer.analyze(history)).isEmpty()
    }
}
