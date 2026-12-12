package com.andrerinas.openheadunit.obd

import com.andrerinas.openheadunit.obd.analytics.AlternatorBatteryAnalyzer
import com.andrerinas.openheadunit.obd.analytics.DtcPreMonitorAnalyzer
import com.andrerinas.openheadunit.obd.analytics.O2CatalystAnalyzer
import com.andrerinas.openheadunit.obd.analytics.OilLifeAnalyzer
import com.andrerinas.openheadunit.obd.pids.ObdPid
import com.andrerinas.openheadunit.obd.pids.ObdPidDecoder
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Golden tests against real scan data (Hyundai IOBD vehicle, Car Scanner ELM adapter,
 * idle snapshot). Raw ELM responses below are reconstructed from the values a reference
 * scanner displays, so every formula assertion is grounded in real-world output rather
 * than synthetic bytes.
 *
 * Reference snapshot: RPM 786, coolant 65 C, STFT -1.6 %, LTFT 6.3 %,
 * O2 B1S1 115 mV, O2 B1S2 700 mV, ECU voltage 14.440 V, speed 0, no pending DTCs.
 * One archived body code B2516 [0xA51600] from the smart-junction module.
 */
class ObdRealWorldGoldenTest {

    private val decoder = ObdPidDecoder()

    @Test
    fun decoderMatchesReferenceScannerValues() {
        val rpm = decoder.decodeMode01("410C0C48")          // (0x0C*256+0x48)/4 = 786
        assertThat(rpm[ObdPid.RPM]).isEqualTo(786.0)

        val speed = decoder.decodeMode01("410D00")
        assertThat(speed[ObdPid.SPEED]).isEqualTo(0.0)

        val coolant = decoder.decodeMode01("410569")        // 0x69 - 40 = 65 C
        assertThat(coolant[ObdPid.COOLANT]).isEqualTo(65.0)

        // Byte 0x7E = 126 -> (126-128)*100/128 = -1.5625; scanner rounds to -1.6 %
        val stft = decoder.decodeMode01("41067E")
        assertThat(stft[ObdPid.FUEL_TRIM_SHORT_1]).isEqualTo(-1.5625)

        // Byte 0x88 = 136 -> (136-128)*100/128 = 6.25; scanner rounds to 6.3 %
        val ltft = decoder.decodeMode01("410788")
        assertThat(ltft[ObdPid.FUEL_TRIM_LONG_1]).isEqualTo(6.25)

        // 0x17 = 23 -> 23/200 = 0.115 V = 115 mV (second byte is trim, ignored)
        val o2b1s1 = decoder.decodeMode01("41141780")
        assertThat(o2b1s1[ObdPid.O2_B1S1]).isEqualTo(0.115)

        // 0x8C = 140 -> 0.7 V = 700 mV
        val o2b1s2 = decoder.decodeMode01("41158C80")
        assertThat(o2b1s2[ObdPid.O2_B1S2]).isEqualTo(0.7)

        // (0x38*256+0x68)/1000 = 14440/1000 = 14.440 V
        val voltage = decoder.decodeMode01("41423868")
        assertThat(voltage[ObdPid.CONTROL_MODULE_VOLTAGE]).isEqualTo(14.44)

        // 0x0144 = 324 s = 0.09 h since engine start
        val runTime = decoder.decodeMode01("411F0144")
        assertThat(runTime[ObdPid.RUN_TIME]).isEqualTo(324.0)

        val distanceMil = decoder.decodeMode01("41210008")
        assertThat(distanceMil[ObdPid.DISTANCE_WITH_MIL]).isEqualTo(8.0)
    }

    @Test
    fun decoderHandlesMalformedAndUnknownResponses() {
        assertThat(decoder.decodeMode01("")).isEmpty()
        assertThat(decoder.decodeMode01("NOT A RESPONSE")).isEmpty()
        assertThat(decoder.decodeMode01("41")).isEmpty()          // mode byte only, no data
        assertThat(decoder.decodeMode01("41FF00")).isEmpty()      // unsupported PID decodes to nothing
    }

    @Test
    fun decoderDecodesBodyDtcFromRealReport() {
        // Real smart-junction archive code: [0xA51600] -> letter bits 10 = B, digits 2516.
        val body = decoder.decodePendingDtc("47 A5 16 00")
        assertThat(body).containsExactly("B2516")

        // Powertrain example from the spec: 47 01 71 -> P0171; trailing 00 00 is padding.
        val powertrain = decoder.decodePendingDtc("47 01 71 00 00 00")
        assertThat(powertrain).containsExactly("P0171")

        assertThat(decoder.decodePendingDtc("47 00 00")).isEmpty() // all padding
        assertThat(decoder.decodePendingDtc("47 01")).isEmpty()    // odd byte count
    }

    /**
     * A healthy idle car must never raise WARNING or CRITICAL. Twelve samples model the
     * reference snapshot: charging voltage ~14.4 V at ~800 rpm, mild trims, swinging O2,
     * warm coolant, no pending codes, tiny MIL distance.
     */
    @Test
    fun healthyIdleCarRaisesNoAlarms() {
        val base = 1_700_000_000_000L
        val samples = (0 until 12).map { i ->
            val t = base + i * 1_000L
            ObdSample(
                timestamp = t,
                pids = mapOf(
                    ObdPid.RPM to 780.0 + (i % 3) * 30.0,
                    ObdPid.SPEED to 0.0,
                    ObdPid.COOLANT to 65.0 + i * 2.0,
                    ObdPid.CONTROL_MODULE_VOLTAGE to 14.35 + (i % 4) * 0.03,
                    ObdPid.FUEL_TRIM_SHORT_1 to -2.0 + (i % 5) * 0.8,
                    ObdPid.FUEL_TRIM_LONG_1 to 6.0 + (i % 3) * 0.4,
                    ObdPid.O2_B1S1 to if (i % 2 == 0) 0.15 else 0.45,
                    ObdPid.O2_B1S2 to if (i % 2 == 0) 0.65 else 0.35,
                    ObdPid.DISTANCE_WITH_MIL to 8.0 + i * 0.01,
                ),
                dtcPending = emptyList(),
            )
        }

        val analyzers: List<HealthAnalyzer> = listOf(
            AlternatorBatteryAnalyzer(),
            O2CatalystAnalyzer(),
            DtcPreMonitorAnalyzer(),
            OilLifeAnalyzer(),
        )

        for (analyzer in analyzers) {
            val alarms = analyzer.analyze(samples)
                .filter { it.severity == Severity.WARNING || it.severity == Severity.CRITICAL }
            check(alarms.isEmpty()) {
                "${analyzer.id} raised a false alarm on a healthy idle car: ${alarms.map { it.title }}"
            }
        }
    }
}