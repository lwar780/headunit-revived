package com.andrerinas.openheadunit.obd.pids

private const val MODE01_RESPONSE = 0x41
private const val MODE07_RESPONSE = 0x47
private const val HEX_DIGITS = "0123456789ABCDEF"

/**
 * Pure decoder for ELM327 Mode 01 (current data) and Mode 07 (pending DTC) responses.
 *
 * Never throws. Any malformed, short, non-hex, or wrong-mode response yields an empty
 * result. Input is normalized first: all whitespace removed, uppercased.
 *
 * Mode 01 response layout: `41 PID A [B]`. The key is `"01" + PID` (see [ObdPid]).
 *
 * Formulas (SAE J1979), A = first data byte, B = second data byte:
 * - [ObdPid.LOAD]                  `A * 100 / 255` %
 * - [ObdPid.COOLANT]               `A - 40` °C
 * - [ObdPid.FUEL_TRIM_SHORT_1]     `(A - 128) * 100 / 128` % (signed)
 * - [ObdPid.FUEL_TRIM_LONG_1]      `(A - 128) * 100 / 128` % (signed)
 * - [ObdPid.FUEL_PRESSURE]         `A * 3` kPa (gauge)
 * - [ObdPid.RPM]                   `(A * 256 + B) / 4` rpm
 * - [ObdPid.SPEED]                 `A` km/h
 * - [ObdPid.INTAKE_TEMP]           `A - 40` °C
 * - [ObdPid.MAF]                   `(A * 256 + B) / 100` g/s
 * - [ObdPid.O2_B1S1]..[ObdPid.O2_B1S4] `A / 200` V (sensor voltage; B is the trim, ignored)
 * - [ObdPid.RUN_TIME]              `A * 256 + B` s
 * - [ObdPid.DISTANCE_WITH_MIL]     `A * 256 + B` km
 * - [ObdPid.FUEL_LEVEL]            `A * 100 / 255` %
 * - [ObdPid.DISTANCE_SINCE_CLEAR]  `A * 256 + B` km
 * - [ObdPid.CONTROL_MODULE_VOLTAGE] `(A * 256 + B) / 1000` V
 *
 * Unknown PIDs decode to nothing (empty map); unsupported-PID reporting belongs to the
 * protocol layer, not here.
 */
class ObdPidDecoder {

    /**
     * Decodes one Mode 01 response into a map with one entry keyed by [ObdPid] constant.
     * Returns an empty map for anything it cannot decode.
     */
    fun decodeMode01(response: String): Map<String, Double> = runCatching {
        val bytes = parseHex(normalize(response)) ?: return@runCatching emptyMap<String, Double>()
        if (bytes.size < 3 || bytes[0] != MODE01_RESPONSE) return@runCatching emptyMap<String, Double>()
        val key = "01" + bytes[1].toHexByte()
        val value = decodeValue(key, bytes) ?: return@runCatching emptyMap<String, Double>()
        mapOf(key to value)
    }.getOrDefault(emptyMap())

    /**
     * Decodes one Mode 07 response into standard DTC strings such as `"P0171"`.
     *
     * Encoding (SAE J2012), two big-endian bytes per code:
     * - byte1 bits 7-6: system letter. 00 = P (powertrain), 01 = C (chassis),
     *   10 = B (body), 11 = U (network).
     * - byte1 bits 5-4: first digit, 0-3.
     * - byte1 bits 3-0: second digit, hex nibble.
     * - byte2 bits 7-4 and 3-0: third and fourth digits, hex nibbles.
     *
     * Example: `47 01 71` → `P0171`. `47 C1 71` → `U0171`. `00 00` pairs are padding and
     * skipped. Malformed input yields an empty list; a lone trailing payload byte is padding
     * real adapters add, so it is ignored rather than rejecting the whole report.
     */
    fun decodePendingDtc(response: String): List<String> = runCatching {
        val bytes = parseHex(normalize(response)) ?: return@runCatching emptyList<String>()
        if (bytes.isEmpty() || bytes[0] != MODE07_RESPONSE) return@runCatching emptyList<String>()
        // A lone trailing byte (odd data count) is padding real adapters add inconsistently;
        // decode the complete pairs and ignore the orphan instead of rejecting the report.
        val codes = mutableListOf<String>()
        var i = 1
        while (i + 1 < bytes.size) {
            val hi = bytes[i]
            val lo = bytes[i + 1]
            if (hi != 0 || lo != 0) codes.add(decodeDtc(hi, lo))
            i += 2
        }
        codes
    }.getOrDefault(emptyList())

    private fun decodeValue(key: String, b: IntArray): Double? {
        val a = b.getOrNull(2) ?: return null
        // Two-byte value A*256+B. Null when the response carries only one data byte.
        val word: Int? = b.getOrNull(3)?.let { a * 256 + it }
        return when (key) {
            ObdPid.LOAD -> a * 100.0 / 255.0
            ObdPid.COOLANT -> a - 40.0
            ObdPid.FUEL_TRIM_SHORT_1, ObdPid.FUEL_TRIM_LONG_1 -> (a - 128) * 100.0 / 128.0
            ObdPid.FUEL_PRESSURE -> a * 3.0
            ObdPid.RPM -> word?.let { it / 4.0 }
            ObdPid.SPEED -> a.toDouble()
            ObdPid.INTAKE_TEMP -> a - 40.0
            ObdPid.MAF -> word?.let { it / 100.0 }
            ObdPid.O2_B1S1, ObdPid.O2_B1S2, ObdPid.O2_B1S3, ObdPid.O2_B1S4 -> a / 200.0
            ObdPid.RUN_TIME -> word?.toDouble()
            ObdPid.DISTANCE_WITH_MIL -> word?.toDouble()
            ObdPid.FUEL_LEVEL -> a * 100.0 / 255.0
            ObdPid.DISTANCE_SINCE_CLEAR -> word?.toDouble()
            ObdPid.CONTROL_MODULE_VOLTAGE -> word?.let { it / 1000.0 }
            else -> null
        }
    }

    private fun decodeDtc(hi: Int, lo: Int): String {
        val letter = when ((hi shr 6) and 0x3) {
            0 -> 'P'
            1 -> 'C'
            2 -> 'B'
            else -> 'U'
        }
        val digit1 = (hi shr 4) and 0x3
        val digit2 = hi and 0xF
        val digit3 = (lo shr 4) and 0xF
        val digit4 = lo and 0xF
        return "$letter$digit1${HEX_DIGITS[digit2]}${HEX_DIGITS[digit3]}${HEX_DIGITS[digit4]}"
    }

    private fun normalize(response: String): String =
        response.filterNot { it.isWhitespace() }.uppercase()

    /** Parses an even-length hex string into bytes. Returns null on empty or non-hex input. */
    private fun parseHex(hex: String): IntArray? {
        if (hex.isEmpty() || hex.length % 2 != 0) return null
        val out = IntArray(hex.length / 2)
        for (i in out.indices) {
            val hi = hex[i * 2].digitToIntOrNull(16) ?: return null
            val lo = hex[i * 2 + 1].digitToIntOrNull(16) ?: return null
            out[i] = hi * 16 + lo
        }
        return out
    }

    private fun Int.toHexByte(): String = toString(16).uppercase().padStart(2, '0')
}
