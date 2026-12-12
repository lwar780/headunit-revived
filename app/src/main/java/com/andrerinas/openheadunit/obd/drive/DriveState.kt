package com.andrerinas.openheadunit.obd.drive

/**
 * Whether the vehicle is standing still or moving. Fused from the device accelerometer and,
 * when an OBD adapter is connected, the SPEED PID (010D) — speed is authoritative while the
 * adapter polls, the accelerometer covers the gaps ( ignition-off sessions, adapter dropouts).
 *
 * minSdk 16: plain enum + `synchronized` list hub, no newer collections.
 */
enum class DriveState { PARKED, MOVING }

/**
 * Single source of truth for the current [DriveState]. Producers (the accelerometer/OBD fusion
 * detector) call [update]; consumers (themed overlay pills, drive-aware theming) read [state]
 * and subscribe via [addListener]. All calls are thread-safe; listeners fire on the calling
 * thread and must stay cheap.
 */
object DriveStateHub {

    @Volatile
    var state: DriveState = DriveState.PARKED
        private set

    private val listeners = mutableListOf<(DriveState) -> Unit>()

    /** Publishes [newState]; listeners fire only when the state actually changes. */
    fun update(newState: DriveState) {
        val changed = synchronized(this) {
            if (state == newState) false
            else {
                state = newState
                true
            }
        }
        if (!changed) return
        val snapshot = synchronized(listeners) { listeners.toList() }
        for (listener in snapshot) listener(newState)
    }

    fun addListener(listener: (DriveState) -> Unit) {
        synchronized(listeners) { listeners.add(listener) }
    }

    fun removeListener(listener: (DriveState) -> Unit) {
        synchronized(listeners) { listeners.remove(listener) }
    }
}