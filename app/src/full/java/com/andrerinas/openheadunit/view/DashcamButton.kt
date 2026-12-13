package com.andrerinas.openheadunit.view

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import com.andrerinas.openheadunit.dashcam.DashcamHub
import kotlin.math.min

/**
 * Play/pause dashcam button. Tap starts or stops recording; long-press saves the current ring as
 * an event clip. It reacts to the tap immediately: the icon flips on the touch, not on the camera.
 */
class DashcamButton @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    /** Asks the owner to start (true) or pause (false) recording. */
    var onToggle: ((Boolean) -> Unit)? = null
    var onSaveNow: (() -> Unit)? = null
    var onNeedPermission: (() -> Unit)? = null

    private val handler = Handler(Looper.getMainLooper())
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val icon = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val playPath = Path()
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }

    private var state = DashcamHub.State.STOPPED
    private var longPressFired = false

    private val hubListener: (DashcamHub.State) -> Unit = { next ->
        post {
            state = next
            invalidate()
        }
    }

    private val longPress = Runnable {
        longPressFired = true
        onSaveNow?.invoke()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        state = DashcamHub.state
        DashcamHub.addListener(hubListener)
        isClickable = true
        contentDescription = "Dashcam"
    }

    override fun onDetachedFromWindow() {
        DashcamHub.removeListener(hubListener)
        handler.removeCallbacks(longPress)
        super.onDetachedFromWindow()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                longPressFired = false
                handler.postDelayed(longPress, LONG_PRESS_MS)
                isPressed = true
                return true
            }
            MotionEvent.ACTION_UP -> {
                handler.removeCallbacks(longPress)
                isPressed = false
                if (!longPressFired) toggle()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(longPress)
                isPressed = false
                return true
            }
        }
        return true
    }

    private fun toggle() {
        val wantsRecording = state != DashcamHub.State.RECORDING && state != DashcamHub.State.STARTING
        if (wantsRecording && ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA)
            != PackageManager.PERMISSION_GRANTED
        ) {
            onNeedPermission?.invoke()
            return
        }
        onToggle?.invoke(wantsRecording)
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val radius = min(width, height) / 2f - RING_W - 2f
        if (radius <= 0f) return

        fill.color = if (isPressed) BG_PRESSED else BG
        canvas.drawCircle(cx, cy, radius, fill)

        ring.color = colorFor(state)
        ring.strokeWidth = RING_W
        canvas.drawCircle(cx, cy, radius, ring)

        val recording = state == DashcamHub.State.RECORDING || state == DashcamHub.State.STARTING
        icon.color = Color.WHITE
        if (recording) {
            val half = radius * 0.28f
            canvas.drawRect(cx - half, cy - half, cx - half * 0.3f, cy + half, icon)
            canvas.drawRect(cx + half * 0.3f, cy - half, cx + half, cy + half, icon)
        } else {
            playPath.reset()
            playPath.moveTo(cx - radius * 0.28f, cy - radius * 0.38f)
            playPath.lineTo(cx + radius * 0.4f, cy)
            playPath.lineTo(cx - radius * 0.28f, cy + radius * 0.38f)
            playPath.close()
            canvas.drawPath(playPath, icon)
        }

        // Flash white when a clip was just saved, so a long-press is visibly acknowledged.
        val sinceEvent = System.currentTimeMillis() - DashcamHub.lastEventAtMs
        if (DashcamHub.lastEventAtMs > 0 && sinceEvent in 0L..FLASH_MS) {
            ring.color = Color.WHITE
            canvas.drawCircle(cx, cy, radius, ring)
            postInvalidateDelayed(FLASH_MS - sinceEvent)
        }

        label.color = Color.WHITE
        label.textSize = radius * 0.32f
        canvas.drawText(labelFor(state), cx, height - 2f, label)
    }

    private fun colorFor(state: DashcamHub.State): Int = when (state) {
        DashcamHub.State.RECORDING -> REC
        DashcamHub.State.STARTING -> AMBER
        DashcamHub.State.OVERHEATED -> AMBER
        DashcamHub.State.ERROR -> Color.GRAY
        else -> IDLE
    }

    private fun labelFor(state: DashcamHub.State): String = when (state) {
        DashcamHub.State.RECORDING -> "REC"
        DashcamHub.State.STARTING -> "…"
        DashcamHub.State.OVERHEATED -> "HOT"
        DashcamHub.State.ERROR -> "ERR"
        else -> "CAM"
    }

    private companion object {
        const val RING_W = 4f
        const val LONG_PRESS_MS = 550L
        const val FLASH_MS = 1_500L
        const val REC = 0xFFE53935.toInt()
        const val AMBER = 0xFFFFB300.toInt()
        const val IDLE = 0xFF9E9E9E.toInt()
        const val BG = 0xB3000000.toInt()
        const val BG_PRESSED = 0xD9303030.toInt()
    }
}
