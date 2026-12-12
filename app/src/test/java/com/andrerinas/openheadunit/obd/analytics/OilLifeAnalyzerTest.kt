package com.andrerinas.openheadunit.obd.analytics

import com.andrerinas.openheadunit.obd.ObdSample
import com.andrerinas.openheadunit.obd.Severity
import com.andrerinas.openheadunit.obd.pids.ObdPid
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class OilLifeAnalyzerTest {

    private val analyzer = OilLifeAnalyzer()

    private fun sample(sinceClear: Double? = null, withMil: Double? = null): ObdSample {
        val pids = buildMap<String, Double> {
            sinceClear?.let { put(ObdPid.DISTANCE_SINCE_CLEAR, it) }
            withMil?.let { put(ObdPid.DISTANCE_WITH_MIL, it) }
        }
        return ObdSample(timestamp = 0L, pids = pids)
    }

    @Test
    fun dueWithin800Km_watches_withRemainingDistance() {
        // 8000 - 7500 = 500 km remaining
        val history = List(10) { sample(sinceClear = 7500.0) }

        val signals = analyzer.analyze(history)

        assertThat(signals).hasSize(1)
        val s = signals.single()
        assertThat(s.id).isEqualTo("oil.life")
        assertThat(s.title).isEqualTo("Oil service due in ~500 km")
        assertThat(s.severity).isEqualTo(Severity.WATCH)
        assertThat(s.metric).isWithin(1e-6).of(500.0)
        assertThat(s.unit).isEqualTo("km")
    }

    @Test
    fun fallsBackToDistanceWithMil_whenSinceClearAbsent() {
        // 8000 - 7300 = 700 km remaining
        val history = List(10) { sample(withMil = 7300.0) }

        val signals = analyzer.analyze(history)

        assertThat(signals).hasSize(1)
        assertThat(signals.single().title).isEqualTo("Oil service due in ~700 km")
    }

    @Test
    fun intervalCycles_withModularDistance() {
        // 15300 mod 8000 = 7300, so 700 km remaining in the current cycle.
        val history = List(10) { sample(sinceClear = 15300.0) }

        val signals = analyzer.analyze(history)

        assertThat(signals).hasSize(1)
        assertThat(signals.single().title).isEqualTo("Oil service due in ~700 km")
    }

    @Test
    fun plentyRemaining_emitsNothing() {
        // 8000 - 2000 = 6000 km remaining
        assertThat(analyzer.analyze(List(10) { sample(sinceClear = 2000.0) })).isEmpty()
    }

    @Test
    fun noDistancePids_emitsNothing_andNeverThrows() {
        assertThat(analyzer.analyze(List(10) { sample() })).isEmpty()
        assertThat(analyzer.analyze(emptyList())).isEmpty()
    }

    @Test
    fun shortHistory_belowMinSamples_emitsNothing() {
        assertThat(analyzer.analyze(List(9) { sample(sinceClear = 7500.0) })).isEmpty()
    }
}
