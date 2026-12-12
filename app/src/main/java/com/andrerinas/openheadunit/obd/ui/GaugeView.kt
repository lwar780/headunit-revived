package com.andrerinas.openheadunit.obd.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View

/**
 * Circular, custom-drawn gauge: a 270 degree track, a value arc (fraction 0..1), a centre
 * value with its unit, and a title below the dial. Colours are fixed and theme-agnostic:
 * accent [ACCENT_COLOR] on a [FACE_COLOR] face.
 *
 * Allocation policy: every Paint, RectF and FontMetrics is created once, here. Geometry and
 * text metrics are computed in [onSizeChanged] only, so [onDraw] allocates nothing. Setters
 * call invalidate() only when the value actually changes.
 *
 * Main thread only. Uses the plain Canvas API, so it runs on minSdk 16.
 */
class GaugeView(context: Context) : View(context) {

    var title: String = ""
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var unit: String = ""
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private var fraction: Float = 0f
    private var valueText: String = ""

    private val facePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = FACE_COLOR
    }
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = TRACK_COLOR
    }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = ACCENT_COLOR
    }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = TEXT_COLOR
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = SUBTEXT_COLOR
        textAlign = Paint.Align.CENTER
    }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = SUBTEXT_COLOR
        textAlign = Paint.Align.CENTER
    }

    private val arcBounds = RectF()
    private val fontMetrics = Paint.FontMetrics()

    // Layout results, recomputed in onSizeChanged only.
    private var centerX = 0f
    private var centerY = 0f
    private var radius = 0f
    private var valueBaseline = 0f
    private var unitBaseline = 0f
    private var titleBaseline = 0f

    /**
     * Sets the arc fraction (clamped to 0..1, NaN treated as 0) and the centre value text,
     * e.g. `setValue(0.4f, "2800")`. Call from the main thread.
     */
    fun setValue(fraction: Float, label: String) {
        val clamped = if (fraction.isNaN()) 0f else fraction.coerceIn(0f, 1f)
        if (clamped == this.fraction && label == valueText) return
        this.fraction = clamped
        valueText = label
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val density = resources.displayMetrics.density

        val titleSize = maxOf(TITLE_MIN_DP * density, h * TITLE_RATIO)
        titlePaint.textSize = titleSize
        val titleBand = titleSize * 1.6f

        val diameter = minOf(w.toFloat(), h - titleBand).coerceAtLeast(0f)
        radius = diameter / 2f
        centerX = w / 2f
        centerY = (h - titleBand) / 2f

        val stroke = diameter * STROKE_RATIO
        trackPaint.strokeWidth = stroke
        arcPaint.strokeWidth = stroke
        val inset = stroke / 2f + diameter * INSET_RATIO
        arcBounds.set(
            centerX - radius + inset,
            centerY - radius + inset,
            centerX + radius - inset,
            centerY + radius - inset,
        )

        valuePaint.textSize = diameter * VALUE_TEXT_RATIO
        unitPaint.textSize = diameter * UNIT_TEXT_RATIO

        // Centre the value and unit block vertically on the dial.
        valuePaint.getFontMetrics(fontMetrics)
        val valueAscent = -fontMetrics.ascent
        val valueDescent = fontMetrics.descent
        unitPaint.getFontMetrics(fontMetrics)
        val unitAscent = -fontMetrics.ascent
        val unitDescent = fontMetrics.descent
        val blockHeight = valueAscent + valueDescent + unitAscent + unitDescent
        val blockTop = centerY - blockHeight / 2f
        valueBaseline = blockTop + valueAscent
        unitBaseline = valueBaseline + valueDescent + unitAscent

        titlePaint.getFontMetrics(fontMetrics)
        titleBaseline = h - fontMetrics.descent - titleSize * 0.2f
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawCircle(centerX, centerY, radius, facePaint)
        canvas.drawArc(arcBounds, START_ANGLE, SWEEP_ANGLE, false, trackPaint)
        if (fraction > 0f) {
            canvas.drawArc(arcBounds, START_ANGLE, SWEEP_ANGLE * fraction, false, arcPaint)
        }
        canvas.drawText(valueText, centerX, valueBaseline, valuePaint)
        if (unit.isNotEmpty()) canvas.drawText(unit, centerX, unitBaseline, unitPaint)
        if (title.isNotEmpty()) canvas.drawText(title, centerX, titleBaseline, titlePaint)
    }

    private companion object {
        /** Angles in Android's convention: 0 is 3 o'clock, positive is clockwise. */
        const val START_ANGLE = 135f
        const val SWEEP_ANGLE = 270f

        const val TITLE_MIN_DP = 12f
        const val TITLE_RATIO = 0.09f
        const val STROKE_RATIO = 0.08f
        const val INSET_RATIO = 0.02f
        const val VALUE_TEXT_RATIO = 0.26f
        const val UNIT_TEXT_RATIO = 0.10f

        val ACCENT_COLOR: Int = Color.parseColor("#4FC3F7")
        val FACE_COLOR: Int = Color.parseColor("#263238")
        val TRACK_COLOR: Int = Color.parseColor("#37474F")
        val TEXT_COLOR: Int = Color.parseColor("#ECEFF1")
        val SUBTEXT_COLOR: Int = Color.parseColor("#B0BEC5")
    }
}
