package com.andrerinas.openheadunit.obd.ui

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.andrerinas.openheadunit.obd.ConnectionState
import com.andrerinas.openheadunit.obd.HealthSignal
import com.andrerinas.openheadunit.obd.ObdSample
import com.andrerinas.openheadunit.obd.ObdService
import com.andrerinas.openheadunit.obd.ObdState
import com.andrerinas.openheadunit.obd.Severity
import java.util.Locale

/**
 * Live OBD screen: RPM and battery voltage dials, a driving score, the active health signals,
 * and start/stop monitoring buttons.
 *
 * Threading: [ObdState.Listener] callbacks arrive on the notifying (worker) thread. They only
 * append to the sample history under a lock and post a refresh to the main thread. All View
 * work happens in [refresh] on the main thread. This screen never touches transports: it reads
 * [ObdState] and starts or stops monitoring through [ObdService].
 */
class ObdGaugeActivity : Activity(), ObdState.Listener {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val refreshTask = Runnable { refresh() }

    /** Sample history for [DrivingScore], bounded to [ObdState.MAX_HISTORY_SAMPLES]. Guarded by its own monitor. */
    private val history = ArrayList<ObdSample>()

    // Main-thread only.
    private var destroyed = false
    private var renderedSignals: List<HealthSignal>? = null

    private lateinit var rpmGauge: GaugeView
    private lateinit var voltageGauge: GaugeView
    private lateinit var scoreText: TextView
    private lateinit var statusText: TextView
    private lateinit var signalList: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildLayout())
        // Register before seeding, so a sample arriving in between is not missed.
        ObdState.addListener(this)
        recordLatestSample()
        refresh()
    }

    override fun onObdStateChanged() {
        // Notifying thread: bookkeeping only, no View access.
        recordLatestSample()
        mainHandler.removeCallbacks(refreshTask)
        mainHandler.post(refreshTask)
    }

    override fun onDestroy() {
        ObdState.removeListener(this)
        destroyed = true
        mainHandler.removeCallbacks(refreshTask)
        super.onDestroy()
    }

    /** Appends the latest sample to the history if it is new. Safe on any thread. */
    private fun recordLatestSample() {
        val sample = ObdState.latestSample ?: return
        synchronized(history) {
            val last = history.lastOrNull()
            if (last != null && last.timestamp == sample.timestamp) return
            history.add(sample)
            while (history.size > ObdState.MAX_HISTORY_SAMPLES) {
                history.removeAt(0)
            }
        }
    }

    /** Main thread only. Reads [ObdState] and pushes the result into the views. */
    private fun refresh() {
        if (destroyed) return

        val sample = ObdState.latestSample
        val rpm = sample?.pids?.get(DrivingScore.PID_RPM)
        rpmGauge.setValue(
            fractionOf(rpm, 0.0, RPM_FULL_SCALE),
            if (rpm == null) NO_VALUE else Math.round(rpm).toString(),
        )
        val volts = sample?.pids?.get(DrivingScore.PID_VOLTAGE)
        voltageGauge.setValue(
            fractionOf(volts, VOLTAGE_MIN, VOLTAGE_MAX),
            if (volts == null) NO_VALUE else String.format(Locale.US, "%.1f", volts),
        )

        val score = synchronized(history) {
            if (history.isEmpty()) null else DrivingScore.score(history)
        }
        scoreText.text = if (score == null) {
            "Drive score: --"
        } else {
            "Drive score: $score (${DrivingScore.grade(score)})"
        }

        val connection = ObdState.connection
        val error = ObdState.lastError
        statusText.text = if (error != null) {
            "${connectionLabel(connection)}: ${error.message} ${error.recovery}"
        } else {
            connectionLabel(connection)
        }

        renderSignals(ObdState.activeSignals)
    }

    /** Rebuilds the signal rows only when the list content changed. */
    private fun renderSignals(signals: List<HealthSignal>) {
        if (signals == renderedSignals) return
        renderedSignals = signals
        signalList.removeAllViews()
        if (signals.isEmpty()) {
            signalList.addView(textView(NO_SIGNALS_TEXT, SUBTEXT_COLOR, 14f, bold = false))
            return
        }
        for (signal in signals) {
            signalList.addView(signalRow(signal))
        }
    }

    private fun signalRow(signal: HealthSignal): View {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.VERTICAL
        row.setBackgroundColor(ROW_COLOR)
        row.setPadding(dp(12), dp(8), dp(12), dp(8))
        val params = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        params.bottomMargin = dp(6)
        row.layoutParams = params

        row.addView(textView(signal.title, severityColor(signal.severity), 16f, bold = true))
        if (signal.detail.isNotEmpty()) {
            row.addView(textView(signal.detail, SUBTEXT_COLOR, 13f, bold = false))
        }
        return row
    }

    private fun buildLayout(): View {
        rpmGauge = GaugeView(this)
        rpmGauge.title = "RPM"
        rpmGauge.unit = "rpm"

        voltageGauge = GaugeView(this)
        voltageGauge.title = "Voltage"
        voltageGauge.unit = "V"

        val gauges = LinearLayout(this)
        gauges.orientation = LinearLayout.HORIZONTAL
        gauges.addView(rpmGauge, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        gauges.addView(voltageGauge, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))

        scoreText = textView("Drive score: --", TEXT_COLOR, 22f, bold = true)
        scoreText.gravity = Gravity.CENTER
        statusText = textView("", SUBTEXT_COLOR, 14f, bold = false)
        statusText.gravity = Gravity.CENTER
        val scoreBox = LinearLayout(this)
        scoreBox.orientation = LinearLayout.VERTICAL
        scoreBox.gravity = Gravity.CENTER_HORIZONTAL
        scoreBox.addView(scoreText)
        scoreBox.addView(statusText)

        signalList = LinearLayout(this)
        signalList.orientation = LinearLayout.VERTICAL
        val scroll = ScrollView(this)
        scroll.addView(signalList, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ))

        val startButton = button("Start monitoring") { ObdService.start(this@ObdGaugeActivity) }
        val stopButton = button("Stop monitoring") { ObdService.stop(this@ObdGaugeActivity) }
        val footer = LinearLayout(this)
        footer.orientation = LinearLayout.HORIZONTAL
        val startParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        startParams.setMargins(dp(4), 0, dp(4), 0)
        val stopParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        stopParams.setMargins(dp(4), 0, dp(4), 0)
        footer.addView(startButton, startParams)
        footer.addView(stopButton, stopParams)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(SCREEN_COLOR)
        val pad = dp(12)
        root.setPadding(pad, pad, pad, pad)
        root.addView(gauges, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 3f))
        root.addView(scoreBox, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ))
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 2f))
        root.addView(footer, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ))
        return root
    }

    private fun button(label: String, onClick: () -> Unit): Button {
        val b = Button(this)
        b.text = label
        b.setTextColor(TEXT_COLOR)
        b.setBackgroundColor(BUTTON_COLOR)
        b.setOnClickListener { onClick() }
        return b
    }

    private fun textView(text: String, color: Int, sizeSp: Float, bold: Boolean): TextView {
        val view = TextView(this)
        view.text = text
        view.setTextColor(color)
        view.textSize = sizeSp
        if (bold) view.setTypeface(Typeface.DEFAULT_BOLD)
        return view
    }

    private fun severityColor(severity: Severity): Int = when (severity) {
        Severity.INFO -> INFO_COLOR
        Severity.WATCH -> WATCH_COLOR
        Severity.WARNING -> WARNING_COLOR
        Severity.CRITICAL -> CRITICAL_COLOR
    }

    private fun connectionLabel(state: ConnectionState): String = when (state) {
        ConnectionState.DISCONNECTED -> "Disconnected"
        ConnectionState.CONNECTING -> "Connecting..."
        ConnectionState.CONNECTED -> "Connected"
        ConnectionState.POLLING -> "Live"
        ConnectionState.ERROR -> "Connection error"
    }

    private fun fractionOf(value: Double?, min: Double, max: Double): Float {
        if (value == null || value.isNaN()) return 0f
        return ((value - min) / (max - min)).toFloat().coerceIn(0f, 1f)
    }

    private fun dp(value: Int): Int = Math.round(value * resources.displayMetrics.density)

    private companion object {
        const val RPM_FULL_SCALE = 7000.0
        const val VOLTAGE_MIN = 11.0
        const val VOLTAGE_MAX = 15.0
        const val NO_VALUE = "--"
        const val NO_SIGNALS_TEXT = "No active signals. Nothing to report right now."

        val SCREEN_COLOR: Int = Color.parseColor("#101A1F")
        val ROW_COLOR: Int = Color.parseColor("#1C2A30")
        val BUTTON_COLOR: Int = Color.parseColor("#37474F")
        val TEXT_COLOR: Int = Color.parseColor("#ECEFF1")
        val SUBTEXT_COLOR: Int = Color.parseColor("#B0BEC5")
        val INFO_COLOR: Int = Color.parseColor("#90A4AE")
        val WATCH_COLOR: Int = Color.parseColor("#FFD54F")
        val WARNING_COLOR: Int = Color.parseColor("#FFB74D")
        val CRITICAL_COLOR: Int = Color.parseColor("#EF5350")
    }
}
