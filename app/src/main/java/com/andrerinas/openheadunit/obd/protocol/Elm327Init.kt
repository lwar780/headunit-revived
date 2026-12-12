package com.andrerinas.openheadunit.obd.protocol

import com.andrerinas.openheadunit.obd.pids.ObdPid

/** ELM327 command tables. Pure data, no I/O. */
object Elm327Init {

    /**
     * Sent in order on every (re)connect. Lenient: any non-error response counts as success.
     * No ATH0: headers stay ON because ISO 9141-2 / KWP2000 / CAN framing require them
     * (real-world Hyundai IOBD profile works with headers; ATH0 risks no-reply/garbage).
     */
    val initSequence: List<String> = listOf("ATZ", "ATL0", "ATS0", "ATE0", "ATSP0", "ATST FF")

    /**
     * Mode 01 PIDs requested on every poll cycle. MONITOR_STATUS and PENDING_DTC_REQUEST are
     * not in this list: [Elm327Protocol] requests them on slower cadences.
     */
    val pollCycle: List<String> = listOf(
        ObdPid.RPM,
        ObdPid.SPEED,
        ObdPid.COOLANT,
        ObdPid.MAF,
        ObdPid.CONTROL_MODULE_VOLTAGE,
        ObdPid.FUEL_TRIM_SHORT_1,
        ObdPid.FUEL_TRIM_LONG_1,
        ObdPid.O2_B1S1,
        ObdPid.DISTANCE_WITH_MIL,
    )

    /** Mode 01 PID 01: monitor status (MIL and readiness). Decoded like other mode 01 PIDs. */
    const val MONITOR_STATUS = "0101"

    /** Mode 07: stored and pending DTC request. ELM327 takes the bare "07"; replies start with "47". */
    const val PENDING_DTC_REQUEST = "07"
}
