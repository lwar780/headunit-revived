package com.andrerinas.openheadunit.obd.alerts

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.obd.AlertSink
import com.andrerinas.openheadunit.obd.HealthSignal
import com.andrerinas.openheadunit.obd.Severity

/**
 * Posts each alert as a system notification, on the channel for its severity.
 *
 * Notification channels exist from API 26. Below that the alert is logged and dropped. The notifier holds no
 * state, and the system NotificationManager is thread-safe, so [emit] may be called from any thread. Never throws.
 */
class ObdAlertNotifier(private val context: Context) : AlertSink {

    private val appContext: Context = context.applicationContext ?: context

    override fun emit(signal: HealthSignal) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                ObdChannels.ensure(appContext)
                val notification = NotificationCompat.Builder(appContext, channelFor(signal.severity))
                    .setSmallIcon(R.drawable.ic_stat_aa)
                    .setContentTitle(signal.title)
                    .setContentText(signal.detail)
                    .setWhen(signal.timestamp)
                    .setAutoCancel(true)
                    .build()
                val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                manager.notify(signal.id.hashCode(), notification)
            } catch (t: Throwable) {
                Log.w(TAG, "Could not post OBD alert '${signal.id}'", t)
            }
        } else {
            Log.w(TAG, "OBD alert '${signal.id}' not shown: notifications need Android 8.0 or newer")
        }
    }

    private fun channelFor(severity: Severity): String = when (severity) {
        Severity.WARNING, Severity.CRITICAL -> ObdChannels.ALERTS
        Severity.WATCH, Severity.INFO -> ObdChannels.INSIGHTS
    }

    companion object {
        private const val TAG = "ObdAlerts"
    }
}

/**
 * Notification channels for the OBD layer. On API 26+ a channel's importance applies to every notification
 * posted to it, so each importance tier gets a channel of its own.
 */
object ObdChannels {
    /** WARNING and CRITICAL alerts: HIGH, so they reach the driver. App.kt also creates it at startup. */
    const val ALERTS: String = App.obdAlertsChannel

    /** WATCH and INFO alerts: DEFAULT. */
    const val INSIGHTS = "obd_insights"

    /** The ongoing foreground-service notification: LOW, so it never interrupts. */
    const val MONITOR = "obd_monitor"

    /** Creates any missing channel. Idempotent; a no-op below API 26. */
    fun ensure(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            createChannel(
                manager,
                ALERTS,
                "OBD Alerts",
                NotificationManager.IMPORTANCE_HIGH,
                "Vehicle warnings from the OBD adapter that need attention",
            )
            createChannel(
                manager,
                INSIGHTS,
                "OBD Insights",
                NotificationManager.IMPORTANCE_DEFAULT,
                "Maintenance reminders and early warning trends",
            )
            createChannel(
                manager,
                MONITOR,
                "OBD Monitoring",
                NotificationManager.IMPORTANCE_LOW,
                "Shown while the OBD adapter is being polled",
            )
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun createChannel(
        manager: NotificationManager,
        id: String,
        name: String,
        importance: Int,
        description: String,
    ) {
        val channel = NotificationChannel(id, name, importance)
        channel.description = description
        channel.setShowBadge(false)
        manager.createNotificationChannel(channel)
    }
}
