package com.andrerinas.openheadunit.obd.drive

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import android.util.Log
import com.andrerinas.openheadunit.obd.ObdState
import com.andrerinas.openheadunit.obd.ConnectionState
import com.andrerinas.openheadunit.obd.pids.ObdPid
import kotlin.math.sqrt

/**
 * Android wiring for the drive fusion: feeds [DrivePolicy] from the device accelerometer and
 * from OBD speed samples published through [ObdState], and pushes the fused result into
 * [DriveStateHub] so themes and UI consumers observe one source of truth.
 *
 * Lifecycle: [start] is idempotent (extra calls are no-ops until [stop]); [stop] removes the
 * sensor listener and the OBD listener and is likewise safe to call without a prior start.
 * OBD samples arrive via [ObdState.Listener] — the published mechanism [ObdService] uses to
 * expose `ObdState.update(...)` — so nothing here touches the transport layer.
 *
 * Both producers fire on their own threads (sensor thread, OBD worker thread); every policy
 * access is serialized by [lock] because [DrivePolicy] is not thread-safe.
 */
class DriveFusionDetector : SensorEventListener {

    private val lock = Any()
    private val policy = DrivePolicy()

    private var sensorManager: SensorManager? = null
    private var accelerometer: Sensor? = null
    private var started = false

    /** Reads the freshest published OBD speed; null means "fall back to accelerometer only". */
    private val obdListener = object : ObdState.Listener {
        override fun onObdStateChanged() {
            val kmh = currentSpeedKmh()
            val state = synchronized(lock) {
                policy.feedSpeed(kmh, SystemClock.elapsedRealtime())
            }
            DriveStateHub.update(state)
        }
    }

    /** Registers the accelerometer and subscribes to OBD samples. Idempotent. */
    fun start(context: Context) {
        synchronized(lock) {
            if (started) return
            val manager = context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
            if (manager == null) {
                Log.w(TAG, "No SensorManager available; drive fusion stays accelerometer-free")
                return
            }
            val sensor = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            sensorManager = manager
            accelerometer = sensor
            started = true
        }
        sensorManager?.let { manager ->
            val sensor = accelerometer
            if (sensor != null) {
                manager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
            }
        }
        ObdState.addListener(obdListener)
        // Seed the hub once so consumers see the current fused state immediately.
        DriveStateHub.update(synchronized(lock) { policy.state })
    }

    /** Unregisters the sensor and the OBD listener. Idempotent. */
    fun stop() {
        ObdState.removeListener(obdListener)
        synchronized(lock) {
            if (!started) return
            sensorManager?.unregisterListener(this)
            sensorManager = null
            accelerometer = null
            started = false
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_ACCELEROMETER) return
        val x = event.values[0]
        val y = event.values[1]
        val z = event.values[2]
        val magnitude = sqrt(x * x + y * y + z * z) - GRAVITY_M_S2
        val state = synchronized(lock) {
            policy.feedAccelerometer(magnitude.toDouble(), SystemClock.elapsedRealtime())
        }
        DriveStateHub.update(state)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // Accuracy shifts do not change the fused state; nothing to do.
    }

    /** Latest OBD SPEED (PID 010D, km/h) or null when disconnected/erroring or PID absent. */
    private fun currentSpeedKmh(): Double? {
        val connection = ObdState.connection
        if (connection == ConnectionState.DISCONNECTED || connection == ConnectionState.ERROR) return null
        return ObdState.latestSample?.pids?.get(ObdPid.SPEED)
    }

    companion object {
        private const val TAG = "DriveFusionDetector"

        /** Standard gravity subtracted so only motion-driven vibration reaches the policy. */
        private const val GRAVITY_M_S2 = 9.80665f
    }
}