package com.andrerinas.openheadunit.dashcam

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.utils.Settings
import java.io.File

/**
 * Owns the camera while the driver has the dashcam on.
 *
 * - Play opens the camera and rolls segments into a ring; pause closes it completely.
 * - A bump (accelerometer) or the emergency button copies the ring into a saved event.
 * - The battery temperature is checked while rolling; a hot device stops video and keeps the
 *   accelerometer-only record, so the app never overheats the head unit.
 */
class DashcamService : Service(), SensorEventListener {

    private lateinit var settings: Settings
    private lateinit var storage: DashcamStorage
    private var stopRecorder: (() -> Unit)? = null
    private var bumpDetector: BumpDetector? = null
    private var sensorManager: SensorManager? = null
    private var eventDir: File? = null
    private var eventUntilMs = 0L
    private var thermalCheck: Runnable? = null

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        storage = DashcamStorage(this)
        storage.prepare()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY -> play()
            ACTION_PAUSE -> paused()
            ACTION_SAVE_NOW -> {
                saveEvent()
                if (stopRecorder == null) stopSelf()
            }
            ACTION_STOP -> {
                stopRecording()
                stopForegroundCompat()
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopRecording()
        super.onDestroy()
    }

    // region actions

    private fun play() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            != PackageManager.PERMISSION_GRANTED
        ) {
            DashcamHub.update(DashcamHub.State.ERROR)
            stopSelf()
            return
        }
        val temp = batteryTempTenths()
        if (!DashcamPolicy.shouldRecord(temp)) {
            DashcamHub.update(DashcamHub.State.OVERHEATED)
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
            DashcamHub.update(DashcamHub.State.ERROR)
            stopSelf()
            return
        }
        ensureForeground()
        DashcamHub.update(DashcamHub.State.STARTING)
        startRecorder()
        startBumpSensor()
        scheduleThermalCheck()
        DashcamHub.update(DashcamHub.State.RECORDING)
    }

    private fun paused() {
        stopRecording()
        DashcamHub.update(DashcamHub.State.PAUSED)
        stopForegroundCompat()
        stopSelf()
    }

    private fun stopRecording() {
        thermalCheck?.let { android.os.Handler(mainLooper).removeCallbacks(it) }
        thermalCheck = null
        stopRecorder?.invoke()
        stopRecorder = null
        sensorManager?.unregisterListener(this)
        sensorManager = null
        bumpDetector = null
        eventDir = null
    }

    private fun saveEvent() {
        val now = System.currentTimeMillis()
        val window = settings.dashcamRollingWindowSeconds
        val dir = storage.saveEvent(now, window)
        eventDir = dir
        eventUntilMs = now + settings.dashcamPostEventSeconds * 1000L
        DashcamHub.markEvent(now)
        storage.pruneEvents()
    }

    // endregion

    // region camera

    @RequiresApi(Build.VERSION_CODES.LOLLIPOP)
    private fun startRecorder() {
        val rec = DashcamRecorder(
            context = this,
            storage = storage,
            onSegment = { file -> onSegmentFinished(file) },
            onError = { error ->
                DashcamHub.update(DashcamHub.State.ERROR)
                stopRecording()
                stopSelf()
            },
        )
        stopRecorder = { rec.stop() }
        try {
            rec.start()
        } catch (e: Exception) {
            DashcamHub.update(DashcamHub.State.ERROR)
            stopRecording()
            stopSelf()
        }
    }

    private fun onSegmentFinished(file: File) {
        val dir = eventDir
        if (dir != null) {
            if (System.currentTimeMillis() < eventUntilMs) {
                storage.copyInto(dir, file)
            } else {
                eventDir = null
                storage.pruneEvents()
            }
        }
        storage.pruneRing(settings.dashcamRollingWindowSeconds)
    }

    // endregion

    // region bump + thermal

    private fun startBumpSensor() {
        val manager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
        val accelerometer = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        bumpDetector = BumpDetector()
        sensorManager = manager
        manager.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_GAME)
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_ACCELEROMETER) return
        val detector = bumpDetector ?: return
        if (detector.onSample(event.values[0], event.values[1], event.values[2], SystemClock.elapsedRealtime())) {
            saveEvent()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun scheduleThermalCheck() {
        val handler = android.os.Handler(mainLooper)
        val runnable = object : Runnable {
            override fun run() {
                if (!DashcamPolicy.shouldRecord(batteryTempTenths())) {
                    stopRecording()
                    DashcamHub.update(DashcamHub.State.OVERHEATED)
                    stopForegroundCompat()
                    stopSelf()
                    return
                }
                handler.postDelayed(this, THERMAL_CHECK_MS)
            }
        }
        thermalCheck = runnable
        handler.postDelayed(runnable, THERMAL_CHECK_MS)
    }

    private fun batteryTempTenths(): Int? =
        registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1)
            ?.takeIf { it > 0 }

    // endregion

    // region notification

    private fun ensureForeground() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Dashcam", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle("Dashcam recording")
            .setContentText("Tap the dashcam button to pause")
            .setSmallIcon(R.drawable.ic_stat_aa)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        startForeground(NOTIFICATION_ID, notification)
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(Service.STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    // endregion

    companion object {
        private const val CHANNEL = "dashcam"
        private const val NOTIFICATION_ID = 42
        private const val THERMAL_CHECK_MS = 30_000L

        const val ACTION_PLAY = "com.andrerinas.openheadunit.dashcam.PLAY"
        const val ACTION_PAUSE = "com.andrerinas.openheadunit.dashcam.PAUSE"
        const val ACTION_SAVE_NOW = "com.andrerinas.openheadunit.dashcam.SAVE_NOW"
        const val ACTION_STOP = "com.andrerinas.openheadunit.dashcam.STOP"

        fun play(context: Context) = send(context, ACTION_PLAY)
        fun pause(context: Context) = send(context, ACTION_PAUSE)
        fun saveNow(context: Context) = send(context, ACTION_SAVE_NOW)
        fun stop(context: Context) = send(context, ACTION_STOP)

        private fun send(context: Context, action: String) {
            val intent = Intent(context, DashcamService::class.java).setAction(action)
            runCatching {
                if (action == ACTION_PLAY) {
                    ContextCompat.startForegroundService(context, intent)
                } else {
                    context.startService(intent)
                }
            }
        }
    }
}
