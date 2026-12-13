package com.andrerinas.openheadunit.dashcam

/**
 * Single source of truth for the dashcam state. The projection button reads it and the service
 * publishes it, so the button flips the instant it is tapped and never blocks on the camera.
 * Modelled on [com.andrerinas.openheadunit.obd.drive.DriveStateHub].
 */
object DashcamHub {
    enum class State {
        /** Camera closed, nothing recorded. */
        STOPPED,

        /** Camera opening; the button already shows recording. */
        STARTING,

        /** Segments rolling into the ring buffer. */
        RECORDING,

        /** Driver paused it; the camera is closed to save heat and battery. */
        PAUSED,

        /** Recording stopped because the battery is too hot. */
        OVERHEATED,

        /** The camera could not be opened. */
        ERROR,
    }

    @Volatile
    var state: State = State.STOPPED
        private set

    /** Wall-clock time of the last saved clip, for the button to flash. */
    @Volatile
    var lastEventAtMs: Long = 0L
        private set

    private val listeners = mutableListOf<(State) -> Unit>()

    fun update(next: State) {
        val changed = synchronized(this) {
            if (state == next) false else {
                state = next
                true
            }
        }
        if (!changed) return
        for (listener in synchronized(listeners) { listeners.toList() }) listener(next)
    }

    fun markEvent(atMs: Long) {
        lastEventAtMs = atMs
    }

    fun addListener(listener: (State) -> Unit) {
        synchronized(listeners) { listeners.add(listener) }
    }

    fun removeListener(listener: (State) -> Unit) {
        synchronized(listeners) { listeners.remove(listener) }
    }

    /** True while the camera should be open. */
    fun wantsCamera(): Boolean = state == State.STARTING || state == State.RECORDING
}
