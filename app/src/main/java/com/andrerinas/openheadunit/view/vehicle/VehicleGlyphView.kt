package com.andrerinas.openheadunit.view.vehicle

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.View
import com.andrerinas.openheadunit.obd.drive.DriveState
import com.andrerinas.openheadunit.obd.drive.DriveStateHub
import com.andrerinas.openheadunit.theme.ThemeBus
import com.andrerinas.openheadunit.theme.ThemeTokens

/**
 * Live car + road glyph: one lightweight Canvas view composing [RoadGlyph] and [CarGlyph].
 *
 * - Road: 6-point trapezoid from [RoadGlyph.anchors] (curvature slides the horizon),
 *   widened by [RoadGlyph.HORIZON_HALF]; centerline dashes scroll via [RoadGlyph.dashes].
 * - Car: body, wheels, hood crease from [CarGlyph].
 * - Colors: latest [ThemeTokens] from ThemeBus.addListener((ThemeTokens) -> Unit).
 * - Motion: DriveStateHub listener; the 100ms ticker only scrolls while MOVING.
 * - [curvature] (-1..1, coerced) drives the turn read.
 */
class VehicleGlyphView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val roadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val wheelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val hoodPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }

    private val roadPath = Path()
    private val bodyPath = Path()
    private val wheelPath = Path()

    private var tokens: ThemeTokens = ThemeBus.tokens()
    private var moving = false
    private var scroll = 0f
    private val scrollSpeed = 60f

    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            if (!moving) return
            scroll += scrollSpeed * tokens.motionScale.coerceIn(0.2f, 2f) * TICK_MS / 1000f
            invalidate()
            handler.postDelayed(this, TICK_MS)
        }
    }

    private val themeListener: (ThemeTokens) -> Unit = { latest ->
        tokens = latest
        invalidate()
    }

    private val driveListener: (DriveState) -> Unit = { state ->
        val wasMoving = moving
        moving = state == DriveState.MOVING
        if (moving && !wasMoving) handler.post(ticker)
        else if (!moving && wasMoving) handler.removeCallbacks(ticker)
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        ThemeBus.addListener(themeListener)
        DriveStateHub.addListener(driveListener)
        moving = DriveStateHub.state == DriveState.MOVING
        if (moving) handler.post(ticker)
    }

    override fun onDetachedFromWindow() {
        ThemeBus.removeListener(themeListener)
        DriveStateHub.removeListener(driveListener)
        handler.removeCallbacks(ticker)
        super.onDetachedFromWindow()
    }

    /** Steering read, coerced to -1..1 (left..right). */
    var curvature: Float = 0f
        set(value) {
            field = value.coerceIn(-1f, 1f)
            invalidate()
        }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val sx = w / RoadGlyph.BASE_W
        val sy = h / RoadGlyph.BASE_H

        // Road trapezoid: horizon -> mid -> bottom, through the anchor centers.
        val (horizonX, midX, bottomHalf) = RoadGlyph.anchors(curvature)
        val midY = (RoadGlyph.HORIZON_Y + RoadGlyph.BASE_H) / 2f
        roadPath.reset()
        roadPath.moveTo((horizonX - RoadGlyph.HORIZON_HALF) * sx, RoadGlyph.HORIZON_Y * sy)
        roadPath.lineTo((midX - bottomHalf * 0.55f) * sx, midY * sy)
        roadPath.lineTo((w / 2f - bottomHalf * sx), h)
        roadPath.lineTo((w / 2f + bottomHalf * sx), h)
        roadPath.lineTo((midX + bottomHalf * 0.55f) * sx, midY * sy)
        roadPath.lineTo((horizonX + RoadGlyph.HORIZON_HALF) * sx, RoadGlyph.HORIZON_Y * sy)
        roadPath.close()
        roadPaint.color = tokens.surface
        canvas.drawPath(roadPath, roadPaint)

        // Scrolling centerline dashes.
        linePaint.color = tokens.textSecondary
        val halfDash = 2f * sx
        for (dash in RoadGlyph.dashes(scroll)) {
            val top = dash[0] * sy
            val bottom = dash[1] * sy
            if (bottom > top) canvas.drawRect(w / 2f - halfDash, top, w / 2f + halfDash, bottom, linePaint)
        }

        // Car: body, wheels, hood crease, all from CarGlyph's shared geometry.
        val carW = w * 0.42f
        val carH = h * 0.42f
        val left = (w - carW) / 2f
        val topCar = h - carH - h * 0.05f
        val radius = CarGlyph.cornerRadius(carW)
        bodyPath.reset()
        bodyPath.addRoundRect(left, topCar, left + carW, topCar + carH, radius, radius, Path.Direction.CW)
        bodyPaint.color = tokens.accent
        canvas.drawPath(bodyPath, bodyPaint)

        wheelPaint.color = tokens.surfaceElevated
        val wheelRadius = carW * 0.05f
        for (wheel in CarGlyph.wheelRects(carW, carH)) {
            // Path.addRoundRect(float...) exists since API 1; Canvas.drawRoundRect needs 21.
            wheelPath.reset()
            wheelPath.addRoundRect(
                left + wheel.left, topCar + wheel.top,
                left + wheel.right, topCar + wheel.bottom,
                wheelRadius, wheelRadius, Path.Direction.CW,
            )
            canvas.drawPath(wheelPath, wheelPaint)
        }

        hoodPaint.color = tokens.textPrimary
        hoodPaint.alpha = 60
        val hoodY = topCar + CarGlyph.hoodLineY(carH)
        canvas.drawLine(left + carW * 0.2f, hoodY, left + carW * 0.8f, hoodY, hoodPaint)
    }

    companion object {
        const val TICK_MS = 100L
    }
}