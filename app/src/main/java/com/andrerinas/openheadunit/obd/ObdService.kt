package com.andrerinas.openheadunit.obd

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.obd.alerts.AlertEngine
import com.andrerinas.openheadunit.obd.alerts.ObdAlertNotifier
import com.andrerinas.openheadunit.obd.alerts.ObdChannels
import com.andrerinas.openheadunit.obd.analytics.AlternatorBatteryAnalyzer
import com.andrerinas.openheadunit.obd.analytics.DtcPreMonitorAnalyzer
import com.andrerinas.openheadunit.obd.analytics.O2CatalystAnalyzer
import com.andrerinas.openheadunit.obd.analytics.OilLifeAnalyzer
import com.andrerinas.openheadunit.obd.analytics.FuelRangeAnalyzer
import com.andrerinas.openheadunit.obd.drive.DriveFusionDetector
import com.andrerinas.openheadunit.obd.protocol.Elm327Protocol
import com.andrerinas.openheadunit.obd.protocol.transport.ObdTransportFactory
import com.andrerinas.openheadunit.obd.protocol.transport.TcpObdTransport
import com.andrerinas.openheadunit.utils.Settings

/**
 * Background OBD monitor. [Elm327Protocol] polls the adapter, every [HealthAnalyzer] runs over a bounded sample
 * history, and an [AlertEngine] decides which signals reach the driver. [ObdState] is the only output the UI reads.
 *
 * The `obdEnabled` setting is the kill-switch. It is read when the service is created, so with it off the service
 * stops straight away and ObdState resets to DISCONNECTED. [stop] does the same for a running service.
 *
 * Threading: [start] and [stop] may be called from any thread. Adapter I/O runs on the session thread and on the
 * protocol's own poll thread. Teardown runs on a short-lived thread, so the main thread never waits on the adapter.
 */
class ObdService : Service() {

    private val lifecycleLock = Any()
    private val historyLock = Any()
    private val history = ArrayList<ObdSample>()
    private val analyzers: List<HealthAnalyzer> by lazy {
        listOf(
            AlternatorBatteryAnalyzer(),
            O2CatalystAnalyzer(),
            DtcPreMonitorAnalyzer(),
            OilLifeAnalyzer(),
            FuelRangeAnalyzer(Settings(applicationContext).tankCapacityLiters),
        )
    }
    /** Accelerometer+OBD speed fusion feeding [com.andrerinas.openheadunit.obd.drive.DriveStateHub]. */
    private val driveDetector = DriveFusionDetector()
    private val alertEngine: AlertEngine by lazy { AlertEngine(ObdAlertNotifier(applicationContext)) }

    // Guarded by lifecycleLock. Set once the session has built its adapter link; cleared in onDestroy.
    private var protocol: Elm327Protocol? = null
    private var transport: ObdTransport? = null

    // Set when shutdown begins. Callbacks check it, so a stopping service never overwrites ObdState.
    @Volatile private var stopping = false

    // Why the service stopped by itself. onDestroy keeps it, so the recovery text stays visible.
    @Volatile private var terminalError: ObdError? = null

    override fun onCreate() {
        super.onCreate()
        try {
            if (!enterForeground()) return
            // Drive-aware theming works with or without an adapter: accelerometer alone suffices.
            driveDetector.start(applicationContext)
            val settings = Settings(this)
            if (!settings.obdEnabled) {
                Log.i(TAG, "OBD monitoring is off; stopping")
                beginStop(null)
                stopSelf()
                return
            }
            startSession(settings.obdTransportType, settings.obdAdapterAddress)
        } catch (t: Throwable) {
            Log.e(TAG, "OBD service failed to start", t)
            reportTerminalError(unexpectedFailure())
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // startForegroundService() expects startForeground() after every call, not only the first.
        if (!stopping) enterForeground()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        val (dyingProtocol, dyingTransport) = synchronized(lifecycleLock) {
            stopping = true
            val pair = protocol to transport
            protocol = null
            transport = null
            pair
        }
        synchronized(historyLock) { history.clear() }
        driveDetector.stop()
        ObdState.update(null, null, ConnectionState.DISCONNECTED, terminalError)
        val releaser = Thread(Runnable { releaseAdapter(dyingProtocol, dyingTransport) }, "obd-teardown")
        releaser.isDaemon = true
        releaser.start()
        super.onDestroy()
    }

    /** Promotes the service to the foreground. Returns false, after stopping the service, if the system refuses. */
    private fun enterForeground(): Boolean = try {
        val notification = buildMonitorNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // connectedDevice only: the one type this service declares in the manifest. ForegroundServiceTypePolicy's
            // baseTypeMask would add mediaPlayback, which is not declared here, and claiming it would be refused.
            startForeground(MONITOR_NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else {
            startForeground(MONITOR_NOTIFICATION_ID, notification)
        }
        true
    } catch (t: Throwable) {
        Log.w(TAG, "Could not enter the foreground", t)
        val failure = if (t is SecurityException) {
            ObdError(
                ObdError.Code.PERMISSION_DENIED,
                "OBD monitoring is missing a permission it needs to run in the background.",
                "Allow the app's permissions in Settings, then turn OBD monitoring on again.",
            )
        } else {
            ObdError(
                ObdError.Code.INIT_FAILED,
                "OBD monitoring could not start in the background.",
                "Open the app and turn OBD monitoring on again.",
            )
        }
        reportTerminalError(failure)
        false
    }

    private fun buildMonitorNotification(): Notification {
        ObdChannels.ensure(this)
        return NotificationCompat.Builder(this, ObdChannels.MONITOR)
            .setSmallIcon(R.drawable.ic_stat_aa)
            .setContentTitle("Vehicle health")
            .setContentText("OBD monitoring active")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    private fun startSession(transportType: String, address: String) {
        val session = Thread(Runnable { runSession(transportType, address) }, "obd-session")
        session.isDaemon = true
        session.start()
    }

    /** Builds the adapter link and starts the protocol. Runs on the session thread and never throws. */
    private fun runSession(transportType: String, address: String) {
        try {
            val link = openTransport(transportType, address)
            val protocol = Elm327Protocol(
                link,
                onSample = { sample -> handleSample(sample) },
                onState = { state, error -> handleState(state, error) },
            )
            val accepted = synchronized(lifecycleLock) {
                if (stopping) {
                    false
                } else {
                    this.transport = link
                    this.protocol = protocol
                    true
                }
            }
            if (!accepted) {
                link.release()
                return
            }
            protocol.start()
        } catch (e: SetupException) {
            reportTerminalError(e.error)
        } catch (t: Throwable) {
            Log.e(TAG, "OBD session failed", t)
            reportTerminalError(unexpectedFailure())
        }
    }

    /** Turns the saved settings into a transport, or throws [SetupException] carrying the text to show the driver. */
    private fun openTransport(transportType: String, address: String): ObdTransport {
        val target = address.trim()
        if (target.isEmpty()) {
            throw SetupException(
                ObdError(
                    ObdError.Code.ADAPTER_NOT_FOUND,
                    "No OBD adapter is set up.",
                    "Choose your adapter in OBD settings, then turn monitoring on.",
                ),
            )
        }
        return when (transportType) {
            KIND_BLE -> {
                if (!BLE_ADDRESS.matches(target)) {
                    throw SetupException(
                        ObdError(
                            ObdError.Code.ADAPTER_NOT_FOUND,
                            "\"$target\" is not a Bluetooth address.",
                            "Pick the adapter again in OBD settings.",
                        ),
                    )
                }
                ObdTransportFactory.createBle(this, target)
            }
            KIND_TCP -> {
                val (host, port) = parseHostPort(target)
                ObdTransportFactory.createTcp(host, port)
            }
            else -> throw SetupException(
                ObdError(
                    ObdError.Code.INIT_FAILED,
                    "Unknown OBD connection type \"$transportType\".",
                    "Choose Bluetooth or Wi-Fi in OBD settings.",
                ),
            )
        }
    }

    /** Accepts "host" or "host:port". The port defaults to [TcpObdTransport.DEFAULT_PORT]. IPv6 is not supported. */
    private fun parseHostPort(target: String): Pair<String, Int> {
        val colons = target.count { it == ':' }
        if (colons == 0) return target to TcpObdTransport.DEFAULT_PORT
        val host = target.substringBefore(':')
        val port = target.substringAfter(':').toIntOrNull()
        if (colons > 1 || host.isEmpty() || port == null || port !in 1..65535) {
            throw SetupException(
                ObdError(
                    ObdError.Code.ADAPTER_NOT_FOUND,
                    "\"$target\" is not a host:port address.",
                    "Enter the Wi-Fi adapter as host:port, for example 192.168.0.10:35000.",
                ),
            )
        }
        return host to port
    }

    /** Runs on the protocol's thread. Appends to the bounded history, analyzes it, and publishes the result. */
    private fun handleSample(sample: ObdSample) {
        if (stopping) return
        try {
            val snapshot = recordSample(sample)
            val signals = analyzers.flatMap { analyzeSafely(it, snapshot) }
            alertEngine.process(signals)
            ObdState.update(sample, alertEngine.active, null, null)
        } catch (t: Throwable) {
            Log.w(TAG, "Dropped an OBD sample that failed to process", t)
        }
    }

    private fun handleState(state: ConnectionState, error: ObdError?) {
        if (stopping) return
        try {
            ObdState.update(null, null, state, error)
        } catch (t: Throwable) {
            Log.w(TAG, "Could not publish OBD state $state", t)
        }
    }

    /** Appends [sample] to the history, trims the oldest entries past the cap, and returns a copy for the analyzers. */
    private fun recordSample(sample: ObdSample): List<ObdSample> = synchronized(historyLock) {
        history.add(sample)
        val excess = history.size - ObdState.MAX_HISTORY_SAMPLES
        if (excess > 0) history.subList(0, excess).clear()
        ArrayList(history)
    }

    private fun analyzeSafely(analyzer: HealthAnalyzer, samples: List<ObdSample>): List<HealthSignal> = try {
        analyzer.analyze(samples)
    } catch (t: Throwable) {
        Log.w(TAG, "Analyzer ${analyzer.id} failed", t)
        emptyList()
    }

    /** Marks shutdown as started. Returns false if it already was, so only the first caller reports an error. */
    private fun beginStop(error: ObdError?): Boolean = synchronized(lifecycleLock) {
        if (stopping) return@synchronized false
        stopping = true
        terminalError = error
        true
    }

    /** Shows [error] in ObdState, then stops the service. */
    private fun reportTerminalError(error: ObdError) {
        if (beginStop(error)) ObdState.update(null, null, ConnectionState.ERROR, error)
        stopSelf()
    }

    private fun unexpectedFailure() = ObdError(
        ObdError.Code.INIT_FAILED,
        "OBD monitoring stopped unexpectedly.",
        "Turn OBD monitoring off and on again. If it keeps happening, check the adapter.",
    )

    /** Stops the protocol and releases the link. Off the main thread, because both can block on I/O. */
    private fun releaseAdapter(protocol: Elm327Protocol?, transport: ObdTransport?) {
        runCatching { protocol?.stop() }.onFailure { Log.w(TAG, "Could not stop the OBD protocol", it) }
        runCatching { transport?.release() }.onFailure { Log.w(TAG, "Could not release the OBD transport", it) }
    }

    /** Raised while setting up the adapter. Carries the message and recovery text for ObdState. */
    private class SetupException(val error: ObdError) : Exception(error.message)

    companion object {
        private const val TAG = "ObdService"

        /** Alert notifications use String.hashCode() ids, so a clash with this one is possible but very unlikely. */
        private const val MONITOR_NOTIFICATION_ID = 0x0B0D
        private const val KIND_BLE = "ble"
        private const val KIND_TCP = "tcp"
        private val BLE_ADDRESS = Regex("^([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}$")

        /** Starts monitoring. Calling it while the service is already running is harmless. */
        fun start(context: Context) {
            val intent = Intent(context, ObdService::class.java)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Could not start OBD monitoring", e)
            }
        }

        /** Stops monitoring. ObdState resets to DISCONNECTED when the service is destroyed. */
        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, ObdService::class.java))
            } catch (e: Exception) {
                Log.w(TAG, "Could not stop OBD monitoring", e)
            }
        }
    }
}
