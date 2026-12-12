package com.andrerinas.openheadunit.obd.analytics

import com.andrerinas.openheadunit.obd.ObdSample
import com.andrerinas.openheadunit.obd.Severity
import com.andrerinas.openheadunit.obd.pids.ObdPid
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AlternatorBatteryAnalyzerTest {

    private val analyzer = AlternatorBatteryAnalyzer()

    private fun sample(rpm: Double?, voltage: Double?, t: Long = 0L): ObdSample {
        val pids = buildMap<String, Double> {
            rpm?.let { put(ObdPid.RPM, it) }
            voltage?.let { put(ObdPid.CONTROL_MODULE_VOLTAGE, it) }
        }
        return ObdSample(timestamp = t, pids = pids)
    }

    private fun engineOff(count: Int, volts: Double) = List(count) { sample(0.0, volts) }
    private fun running(count: Int, rpm: Double, volts: Double) = List(count) { sample(rpm, volts) }

    @Test
    fun weakBattery_engineOffBelow12point2_warns() {
        val history = engineOff(10, 12.0)

        val signals = analyzer.analyze(history)

        assertThat(signals).hasSize(1)
        val s = signals.single()
        assertThat(s.id).isEqualTo("alternator.battery")
        assertThat(s.title).isEqualTo("Battery is weak — expect hard starts")
        assertThat(s.severity).isEqualTo(Severity.WARNING)
        assertThat(s.metric).isWithin(1e-6).of(12.0)
        assertThat(s.unit).isEqualTo("V")
    }

    @Test
    fun alternatorDying_withSagAndWeakOffVoltage_isCritical_andEmitsOnlyOne() {
        val history = engineOff(4, 11.8) + running(6, 2000.0, 12.8)

        val signals = analyzer.analyze(history)

        assertThat(signals).hasSize(1)
        val s = signals.single()
        assertThat(s.title).isEqualTo("Alternator dying — get it checked")
        assertThat(s.severity).isEqualTo(Severity.CRITICAL)
        assertThat(s.unit).isEqualTo("V")
        assertThat(s.metric).isWithin(1e-6).of(12.8)
    }

    @Test
    fun alternatorDying_healthyOffVoltage_isWarning() {
        val history = engineOff(4, 12.6) + running(6, 2000.0, 12.9)

        val signals = analyzer.analyze(history)

        assertThat(signals).hasSize(1)
        assertThat(signals.single().title).isEqualTo("Alternator dying — get it checked")
        assertThat(signals.single().severity).isEqualTo(Severity.WARNING)
    }

    @Test
    fun healthyCharging_andHealthyBattery_emitsNothing() {
        val history = engineOff(4, 12.6) + running(6, 2000.0, 14.1)

        assertThat(analyzer.analyze(history)).isEmpty()
    }

    @Test
    fun shortHistory_belowMinSamples_emitsNothing() {
        val history = engineOff(4, 11.8) + running(5, 2000.0, 12.8) // 9 samples

        assertThat(analyzer.analyze(history)).isEmpty()
    }

    @Test
    fun missingRpm_degradesToNothing_andNeverThrows() {
        val voltageOnly = List(12) { sample(rpm = null, voltage = 11.5) }
        val nothingAtAll = List(12) { sample(rpm = null, voltage = null) }

        assertThat(analyzer.analyze(voltageOnly)).isEmpty()
        assertThat(analyzer.analyze(nothingAtAll)).isEmpty()
        assertThat(analyzer.analyze(emptyList())).isEmpty()
    }
}
