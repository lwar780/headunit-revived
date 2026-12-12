package com.andrerinas.openheadunit.obd.pids

/**
 * OBD-II Mode 01 PID keys (SAE J1979). Each value is `"01"` + the PID number as two
 * uppercase hex digits, e.g. engine RPM is PID 0x0C, so [RPM] = `"010C"`.
 *
 * These values are the map keys of [com.andrerinas.openheadunit.obd.ObdSample.pids]
 * and are exactly what [ObdPidDecoder.decodeMode01] produces. Analyzers must look up
 * samples with these constants, never with string literals.
 */
object ObdPid {
    /** Calculated engine load, %. PID 0x04. */
    const val LOAD = "0104"

    /** Engine coolant temperature, °C. PID 0x05. */
    const val COOLANT = "0105"

    /** Short-term fuel trim, bank 1, %. PID 0x06. */
    const val FUEL_TRIM_SHORT_1 = "0106"

    /** Long-term fuel trim, bank 1, %. PID 0x07. */
    const val FUEL_TRIM_LONG_1 = "0107"

    /** Fuel rail gauge pressure, kPa. PID 0x0A. */
    const val FUEL_PRESSURE = "010A"

    /** Engine speed, rpm. PID 0x0C. */
    const val RPM = "010C"

    /** Vehicle speed, km/h. PID 0x0D. */
    const val SPEED = "010D"

    /** Intake air temperature, °C. PID 0x0F. */
    const val INTAKE_TEMP = "010F"

    /** Mass air flow rate, g/s. PID 0x10. */
    const val MAF = "0110"

    /** O2 sensor bank 1 sensor 1 voltage, V. PID 0x14. */
    const val O2_B1S1 = "0114"

    /** O2 sensor bank 1 sensor 2 voltage, V. PID 0x15. */
    const val O2_B1S2 = "0115"

    /** O2 sensor bank 1 sensor 3 voltage, V. PID 0x16. */
    const val O2_B1S3 = "0116"

    /** O2 sensor bank 1 sensor 4 voltage, V. PID 0x17. */
    const val O2_B1S4 = "0117"

    /** Engine run time since start, s. PID 0x1F. */
    const val RUN_TIME = "011F"

    /** Distance traveled with malfunction indicator lamp on, km. PID 0x21. */
    const val DISTANCE_WITH_MIL = "0121"

    /** Fuel tank level, %. PID 0x2F. */
    const val FUEL_LEVEL = "012F"

    /** Distance traveled since diagnostic codes were cleared, km. PID 0x31. */
    const val DISTANCE_SINCE_CLEAR = "0131"

    /** Control module (battery/alternator) voltage, V. PID 0x42. */
    const val CONTROL_MODULE_VOLTAGE = "0142"
}
