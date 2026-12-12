package com.andrerinas.openheadunit.obd.pids

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ObdPidDecoderTest {

    private val decoder = ObdPidDecoder()

    private fun assertValue(map: Map<String, Double>, key: String, expected: Double) {
        assertThat(map).containsKey(key)
        assertThat(map.getValue(key)).isWithin(1e-6).of(expected)
    }

    // --- Mode 01 ---

    @Test
    fun rpm_decodesPerJ1979() {
        // (0x1A * 256 + 0xF8) / 4 = 6904 / 4
        val result = decoder.decodeMode01("41 0C 1A F8")
        assertThat(result.keys).containsExactly(ObdPid.RPM)
        assertValue(result, ObdPid.RPM, 1726.0)
    }

    @Test
    fun controlModuleVoltage_decodesPerJ1979() {
        // (0x31 * 256 + 0x80) / 1000 = 12672 / 1000
        val result = decoder.decodeMode01("41 42 31 80")
        assertValue(result, ObdPid.CONTROL_MODULE_VOLTAGE, 12.672)
    }

    @Test
    fun fuelTrimLongTerm_isSignedPercent() {
        // (0x83 - 128) * 100 / 128 = 3 * 100 / 128
        val result = decoder.decodeMode01("41 07 83")
        assertValue(result, ObdPid.FUEL_TRIM_LONG_1, 2.34375)
    }

    @Test
    fun fuelTrimNegative_isSigned() {
        // (0x78 - 128) * 100 / 128 = -8 * 100 / 128
        val result = decoder.decodeMode01("41 06 78")
        assertValue(result, ObdPid.FUEL_TRIM_SHORT_1, -6.25)
    }

    @Test
    fun coolantAndIntakeTemperature_subtractOffset() {
        assertValue(decoder.decodeMode01("41 05 7B"), ObdPid.COOLANT, 83.0)
        assertValue(decoder.decodeMode01("41 0F 46"), ObdPid.INTAKE_TEMP, 30.0)
    }

    @Test
    fun speed_isRawByte() {
        assertValue(decoder.decodeMode01("41 0D 3C"), ObdPid.SPEED, 60.0)
    }

    @Test
    fun o2Voltage_isAOver200() {
        assertValue(decoder.decodeMode01("41 14 64 FF"), ObdPid.O2_B1S1, 0.5)
    }

    @Test
    fun mafAndRunTimeAndFuelLevel_decode() {
        assertValue(decoder.decodeMode01("41 10 0A 8C"), ObdPid.MAF, 27.0) // (10*256+140)/100
        assertValue(decoder.decodeMode01("41 1F 01 2C"), ObdPid.RUN_TIME, 300.0)
        assertValue(decoder.decodeMode01("41 2F 80"), ObdPid.FUEL_LEVEL, 128.0 * 100.0 / 255.0)
    }

    @Test
    fun distancePids_decodeAsWord() {
        assertValue(decoder.decodeMode01("41 31 01 F4"), ObdPid.DISTANCE_SINCE_CLEAR, 500.0)
        assertValue(decoder.decodeMode01("41 21 00 64"), ObdPid.DISTANCE_WITH_MIL, 100.0)
    }

    @Test
    fun normalization_acceptsLowercaseAndNoSpaces() {
        assertValue(decoder.decodeMode01("410c1af8"), ObdPid.RPM, 1726.0)
        assertValue(decoder.decodeMode01("41 0c 1a f8\r\n"), ObdPid.RPM, 1726.0)
    }

    @Test
    fun unknownPid_yieldsEmptyMap() {
        assertThat(decoder.decodeMode01("41 00 BE 3F B8 13")).isEmpty()
    }

    @Test
    fun malformed_yieldsEmptyMap() {
        assertThat(decoder.decodeMode01("")).isEmpty()
        assertThat(decoder.decodeMode01("NO DATA")).isEmpty()
        assertThat(decoder.decodeMode01("41 0C 1A")).isEmpty() // short: RPM needs two data bytes
        assertThat(decoder.decodeMode01("41 0C")).isEmpty()
        assertThat(decoder.decodeMode01("41 0C 1A F")).isEmpty() // odd hex length
        assertThat(decoder.decodeMode01("41 0C ZZ F8")).isEmpty() // non-hex
        assertThat(decoder.decodeMode01("7F 01 12")).isEmpty() // negative response
        assertThat(decoder.decodeMode01("42 0C 1A F8")).isEmpty() // wrong mode byte
    }

    // --- Mode 07 (pending DTC) ---

    @Test
    fun pendingDtc_powertrainCode() {
        assertThat(decoder.decodePendingDtc("47 01 71")).containsExactly("P0171")
    }

    @Test
    fun pendingDtc_systemLetterFromTopTwoBits() {
        // 0xC1 = 1100_0001: bits 7-6 = 11 → U (network); first digit = 0; second digit = 1.
        assertThat(decoder.decodePendingDtc("47 C1 71")).containsExactly("U0171")
        // 0x43 = 0100_0011: bits 7-6 = 01 → C (chassis); first digit = 0; second digit = 3.
        assertThat(decoder.decodePendingDtc("47 43 20")).containsExactly("C0320")
    }

    @Test
    fun pendingDtc_multipleCodes_skipsPaddingPairs() {
        assertThat(decoder.decodePendingDtc("47 01 71 04 20 00 00"))
            .containsExactly("P0171", "P0420")
            .inOrder()
    }

    @Test
    fun pendingDtc_noCodes_isEmpty() {
        assertThat(decoder.decodePendingDtc("47 00 00")).isEmpty()
        assertThat(decoder.decodePendingDtc("47")).isEmpty()
    }

    @Test
    fun pendingDtc_malformed_isEmpty() {
        assertThat(decoder.decodePendingDtc("")).isEmpty()
        assertThat(decoder.decodePendingDtc("NO DATA")).isEmpty()
        assertThat(decoder.decodePendingDtc("47 01")).isEmpty() // odd payload
        assertThat(decoder.decodePendingDtc("47 0G 71")).isEmpty() // non-hex
        assertThat(decoder.decodePendingDtc("41 0C 1A F8")).isEmpty() // wrong mode byte
    }
}
