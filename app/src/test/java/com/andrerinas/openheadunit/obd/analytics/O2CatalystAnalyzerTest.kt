package com.andrerinas.openheadunit.obd.analytics

import com.andrerinas.openheadunit.obd.ObdSample
import com.andrerinas.openheadunit.obd.Severity
import com.andrerinas.openheadunit.obd.pids.ObdPid
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class O2CatalystAnalyzerTest {

    private val analyzer = O2CatalystAnalyzer()

    private fun sample(o2: Double? = null, longTrim: Double? = null, shortTrim: Double? = null): ObdSample {
        val pids = buildMap<String, Double> {
            o2?.let { put(ObdPid.O2_B1S1, it) }
            longTrim?.let { put(ObdPid.FUEL_TRIM_LONG_1, it) }
            shortTrim?.let { put(ObdPid.FUEL_TRIM_SHORT_1, it) }
        }
        return ObdSample(timestamp = 0L, pids = pids)
    }

    /** Healthy closed-loop O2 behaviour: swings across 0.45 V every sample. */
    private fun switching(count: Int, longTrim: Double?) = List(count) { i ->
        sample(o2 = if (i % 2 == 0) 0.1 else 0.8, longTrim = longTrim)
    }

    @Test
    fun sustainedLargeTrim_withHealthySwitching_warnsAging() {
        val history = switching(20, longTrim = 18.0)

        val signals = analyzer.analyze(history)

        assertThat(signals).hasSize(1)
        val s = signals.single()
        assertThat(s.id).isEqualTo("o2.catalyst")
        assertThat(s.title).isEqualTo("O2 sensor or catalyst aging — emissions likely to fail soon")
        assertThat(s.severity).isEqualTo(Severity.WARNING)
        assertThat(s.unit).isEqualTo("%")
    }

    @Test
    fun lazySensor_withModerateTrim_watches() {
        // Constant 0.6 V: no rich/lean crossings at all, so the sensor counts as lazy.
        val history = List(20) { sample(o2 = 0.6, longTrim = 12.0) }

        val signals = analyzer.analyze(history)

        assertThat(signals).hasSize(1)
        assertThat(signals.single().title).isEqualTo("O2 sensor responding slowly — monitor")
        assertThat(signals.single().severity).isEqualTo(Severity.WATCH)
    }

    @Test
    fun healthySensor_andSmallTrim_emitsNothing() {
        val history = switching(20, longTrim = 2.0)

        assertThat(analyzer.analyze(history)).isEmpty()
    }

    @Test
    fun lazySensor_withSmallTrim_emitsNothing() {
        val history = List(20) { sample(o2 = 0.6, longTrim = 3.0) }

        assertThat(analyzer.analyze(history)).isEmpty()
    }

    @Test
    fun shortHistory_belowMinSamples_emitsNothing() {
        val history = List(9) { sample(o2 = 0.1, longTrim = 18.0) }

        assertThat(analyzer.analyze(history)).isEmpty()
    }

    @Test
    fun missingO2_stillJudgesTrim_andDegradesGracefully() {
        val history = List(12) { sample(longTrim = 18.0) }

        val signals = analyzer.analyze(history)

        assertThat(signals).hasSize(1)
        assertThat(signals.single().severity).isEqualTo(Severity.WARNING)
    }

    @Test
    fun shortTermTrimFallback_whenLongTermAbsent() {
        val history = List(12) { sample(o2 = 0.1 + (it % 2) * 0.7, shortTrim = 18.0) }

        val signals = analyzer.analyze(history)

        assertThat(signals).hasSize(1)
        assertThat(signals.single().title).isEqualTo("O2 sensor or catalyst aging — emissions likely to fail soon")
    }

    @Test
    fun noTrimData_emitsNothing_andNeverThrows() {
        val o2Only = List(12) { sample(o2 = 0.1) }
        val empty = List(12) { sample() }

        assertThat(analyzer.analyze(o2Only)).isEmpty()
        assertThat(analyzer.analyze(empty)).isEmpty()
        assertThat(analyzer.analyze(emptyList())).isEmpty()
    }
}
