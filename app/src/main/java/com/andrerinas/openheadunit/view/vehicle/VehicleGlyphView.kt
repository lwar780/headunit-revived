package com.andrerinas.openheadunit.view.vehicle

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import com.andrerinas.openheadunit.obd.ConnectionState
import com.andrerinas.openheadunit.obd.ObdState
import android.view.View
import com.andrerinas.openheadunit.obd.drive.DriveState
import com.andrerinas.openheadunit.obd.drive.DriveStateHub
import com.andrerinas.openheadunit.theme.ThemeBus
import com.andrerinas.openheadunit.theme.ThemeTokens
import kotlin.math.abs

/**
 * Live car + road glyph: one lightweight Canvas view composing [RoadGlyph] and [CarGlyph].
 *
 * - Road: 6-point trapezoid from [RoadGlyph.anchors] (curvature slides the horizon),
 *   widened by [RoadGlyph.HORIZON_HALF]; centerline dashes scroll via [RoadGlyph.dashes].
 *   Lane dividers, dash count and shoulder weight come from [RoadCharacter].
 * - Car: body, wheels, hood crease from [CarGlyph], wrapped in a status halo.
 * - Colors: latest [ThemeTokens] from ThemeBus.addListener((ThemeTokens) -> Unit).
 * - Motion: DriveStateHub listener; the 100ms ticker only scrolls while MOVING, and the
 *   OBD speed (PID 010D) scales that scroll.
 * - OBD ([ObdState.Listener]): coolant (PID 0105) tints the halo blue (cool) .. red (hot),
 *   pending DTCs add severity rings, and a DISCONNECTED adapter dims the whole glyph.
 *   State is read on the callback (hopped to the main thread) and cached for [onDraw].
 * - [curvature] (-1..1, coerced) drives the turn read.
 */
class VehicleGlyphView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr), ObdState.Listener {
    private val roadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val wheelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val hoodPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }

    private val roadPath = Path()
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val detailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private var tokens: ThemeTokens = ThemeBus.tokens()
    private var moving = false
    private var scroll = 0f
    private val scrollSpeed = 60f

    // OBD snapshot, refreshed by [applyObdState]. Null speed/coolant = no reading yet.
    private var speedKmh: Float? = null
    private var coolantC: Float? = null
    private var dtcCount = 0
    private var obdDim = false
    private var roadCharacter: RoadCharacter = RoadCharacter.from(null, 0f, false)
    private var obdSyncPending = false
    private var navUrgency = 0f
    private var navLanes: Int? = null

    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            if (!moving) return
            scroll += scrollSpeed * tokens.motionScale.coerceIn(0.2f, 2f) * speedScrollRate() * TICK_MS / 1000f
            invalidate()
            handler.postDelayed(this, TICK_MS)
        }
    }
    private val obdSync = Runnable {
        obdSyncPending = false
        applyObdState()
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
        refreshRoadCharacter()
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        ThemeBus.addListener(themeListener)
        ObdState.addListener(this)
        DriveStateHub.addListener(driveListener)
        moving = DriveStateHub.state == DriveState.MOVING
        if (moving) handler.post(ticker)
        applyObdState()
    }

    override fun onDetachedFromWindow() {
        ThemeBus.removeListener(themeListener)
        DriveStateHub.removeListener(driveListener)
        ObdState.removeListener(this)
        handler.removeCallbacks(ticker)
        handler.removeCallbacks(obdSync)
        obdSyncPending = false
        super.onDetachedFromWindow()
    }

    /** ObdState notifies on the worker thread; the read + redraw happen on the main thread. */
    override fun onObdStateChanged() {
        if (obdSyncPending) return
        obdSyncPending = true
        handler.post(obdSync)
    }

    /** Pulls the latest OBD sample/connection into the fields [onDraw] renders from. */
    private fun applyObdState() {
        val sample = ObdState.latestSample
        val pids = sample?.pids.orEmpty()
        speedKmh = pids[SPEED_PID]?.takeIf { it.isFinite() }?.toFloat()
        coolantC = pids[COOLANT_PID]?.takeIf { it.isFinite() }?.toFloat()
        dtcCount = sample?.dtcPending?.size ?: 0
        obdDim = ObdState.connection == ConnectionState.DISCONNECTED
        refreshRoadCharacter()
        invalidate()
    }

    private fun refreshRoadCharacter() {
        val base = RoadCharacter.from(speedKmh, curvature, DriveStateHub.state == DriveState.MOVING)
        roadCharacter = navLanes?.let { base.copy(laneCount = it) } ?: base
    }

    /** Scroll multiplier from OBD speed: 1x with no reading, ~0.25x crawling .. 3x at 140+ km/h. */
    private fun speedScrollRate(): Float {
        val speed = speedKmh ?: return 1f
        return (0.25f + speed / 50f).coerceIn(0.25f, 3f)
    }

    /** Theme color, with the glyph-wide dim (adapter disconnected) and an optional alpha scale. */
    private fun tinted(color: Int, alphaScale: Float = 1f): Int {
        val alpha = (Color.alpha(color) * alphaScale * (if (obdDim) DIM_FACTOR else 1f)).toInt().coerceIn(0, 255)
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))
    }

    /**
     * Halo color: coolant tint (blue when cool, red when hot) pushed toward the warning
     * shade as pending DTCs accumulate. Null when there is nothing to show.
     */
    private fun haloColor(): Int? {
        val coolant = coolantC
        if (coolant == null && dtcCount <= 0) return null
        val heat = if (coolant == null) 0f else ((coolant - COOLANT_COOL_C) / (COOLANT_HOT_C - COOLANT_COOL_C)).coerceIn(0f, 1f)
        val base = mixColor(HALO_COOL, HALO_HOT, heat)
        val severity = severityLevel(dtcCount)
        return if (severity == 0) base else mixColor(base, HALO_SEVERE, 0.25f * severity)
    }

    /** Steering read, coerced to -1..1 (left..right). */
    var curvature: Float = 0f
        set(value) {
            field = value.coerceIn(-1f, 1f)
            refreshRoadCharacter()
            invalidate()
        }

    /**
     * Next-turn data from the phone. Distance ramps urgency, the turn angle and direction set
     * the bend, and the lane count replaces the speed-band guess. Nulls clear that part.
     */
    fun setNavigation(distanceMeters: Int?, turnAngleDeg: Int?, rightTurn: Boolean?, laneCount: Int?) {
        navUrgency = NavRoadSignal.urgency(distanceMeters)
        navLanes = NavRoadSignal.laneCount(laneCount)
        curvature = NavRoadSignal.curvature(turnAngleDeg, rightTurn, navUrgency)
        refreshRoadCharacter()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val sx = w / RoadGlyph.BASE_W
        val sy = h / RoadGlyph.BASE_H
        val road = roadCharacter

        // Road trapezoid: horizon -> mid -> bottom, through the anchor centers.
        val (horizonX, midX, bottomHalf) = RoadGlyph.anchors(curvature)
        val midY = (RoadGlyph.HORIZON_Y + RoadGlyph.BASE_H) / 2f
        val horizonYPx = RoadGlyph.HORIZON_Y * sy
        val midYPx = midY * sy
        val leftHorizon = (horizonX - RoadGlyph.HORIZON_HALF) * sx
        val rightHorizon = (horizonX + RoadGlyph.HORIZON_HALF) * sx
        val leftMid = (midX - bottomHalf * 0.55f) * sx
        val rightMid = (midX + bottomHalf * 0.55f) * sx
        val leftBottom = w / 2f - bottomHalf * sx
        val rightBottom = w / 2f + bottomHalf * sx
        roadPath.reset()
        roadPath.moveTo(leftHorizon, horizonYPx)
        roadPath.lineTo(leftMid, midYPx)
        roadPath.lineTo(leftBottom, h)
        roadPath.lineTo(rightBottom, h)
        roadPath.lineTo(rightMid, midYPx)
        roadPath.lineTo(rightHorizon, horizonYPx)
        roadPath.close()
        roadPaint.color = tinted(tokens.surface)
        canvas.drawPath(roadPath, roadPaint)

        // Shoulders along both edges; their weight follows RoadCharacter.shoulderWidth.
        haloPaint.color = tinted(tokens.accentSoft, 0.6f + 0.4f * navUrgency)
        haloPaint.strokeWidth = (1f + 5f * road.shoulderWidth) * sx
        canvas.drawLine(leftHorizon, horizonYPx, leftMid, midYPx, haloPaint)
        canvas.drawLine(leftMid, midYPx, leftBottom, h, haloPaint)
        canvas.drawLine(rightHorizon, horizonYPx, rightMid, midYPx, haloPaint)
        canvas.drawLine(rightMid, midYPx, rightBottom, h, haloPaint)

        // Scrolling centerline dashes; denser markings (highway) show more of them.
        linePaint.color = tinted(tokens.textSecondary)
        val halfDash = 2f * sx
        val dashes = RoadGlyph.dashes(scroll, (2.5f + road.dashDensity * 5f).toInt().coerceIn(2, 6))
        for (dash in dashes) {
            val top = dash[0] * sy
            val bottom = dash[1] * sy
            if (bottom > top) canvas.drawRect(w / 2f - halfDash, top, w / 2f + halfDash, bottom, linePaint)
        }

        // Lane dividers per side of the centerline, one per extra lane, scrolling with it.
        if (road.laneCount > 1) {
            detailPaint.color = tinted(tokens.textSecondary, 0.5f)
            val halfLane = halfDash * 0.6f
            for (dash in dashes) {
                val top = dash[0] * sy
                val bottom = dash[1] * sy
                val (center, half) = roadSpan((dash[0] + dash[1]) / 2f, horizonX, midX, bottomHalf)
                for (lane in 1 until road.laneCount) {
                    val offset = lane.toFloat() / road.laneCount * half * 0.9f
                    canvas.drawRect((center - offset) * sx - halfLane, top, (center - offset) * sx + halfLane, bottom, detailPaint)
                    canvas.drawRect((center + offset) * sx - halfLane, top, (center + offset) * sx + halfLane, bottom, detailPaint)
                }
            }
        }

        // Car: body, wheels, hood crease, all from CarGlyph's shared geometry.
        val carW = w * 0.42f
        val carH = h * 0.42f
        val left = (w - carW) / 2f
        val topCar = h - carH - h * 0.05f
        bodyPaint.color = tinted(tokens.accent)
        // Plain rects: drawRoundRect/addRoundRect trip NewApi at min 16.
        canvas.drawRect(left, topCar, left + carW, topCar + carH, bodyPaint)

        wheelPaint.color = tinted(tokens.surfaceElevated)
        for (wheel in CarGlyph.wheelRects(carW, carH)) {
            canvas.drawRect(
                left + wheel.left, topCar + wheel.top,
                left + wheel.right, topCar + wheel.bottom, wheelPaint,
            )
        }

        hoodPaint.color = tinted(tokens.textPrimary, 60f / 255f)
        hoodPaint.strokeWidth = 3f
        val hoodY = topCar + CarGlyph.hoodLineY(carH)
        canvas.drawLine(left + carW * 0.2f, hoodY, left + carW * 0.8f, hoodY, hoodPaint)

        // Status halo: nested stroked rects around the body; one more ring per severity level.
        val halo = haloColor()
        if (halo != null) {
            val severity = severityLevel(dtcCount)
            val stroke = 2f * sx
            // Fits inside the gap under the car so the lowest ring is never clipped.
            val gap = minOf(4f * sx, (h * 0.05f - stroke) / (1 + severity))
            haloPaint.color = tinted(halo, (HALO_ALPHA + 40 * severity) / 255f)
            haloPaint.strokeWidth = stroke
            for (ring in 1..(1 + severity)) {
                val pad = ring * gap + stroke / 2f
                canvas.drawRect(
                    left - pad, topCar - pad,
                    left + carW + pad, topCar + carH + pad, haloPaint,
                )
            }
        }
    }

    companion object {
        const val TICK_MS = 100L

        /** OBD PID keys: vehicle speed and coolant temperature. */
        private const val SPEED_PID = "010D"
        private const val COOLANT_PID = "0105"

        /** Coolant below this reads cool (blue), at/above it reads hot (red). */
        private const val COOLANT_COOL_C = 60f
        private const val COOLANT_HOT_C = 110f

        private const val HALO_COOL = 0xFF4285F4.toInt()
        private const val HALO_HOT = 0xFFF44336.toInt()
        private const val HALO_SEVERE = 0xFFFF5722.toInt()
        private const val HALO_ALPHA = 70

        /** Paint alpha kept when the OBD adapter is disconnected. */
        private const val DIM_FACTOR = 0.4f

        /** 0 = healthy, then 1 code, 2-3 codes, 4+ codes. */
        private fun severityLevel(dtcCount: Int): Int = when {
            dtcCount <= 0 -> 0
            dtcCount == 1 -> 1
            dtcCount <= 3 -> 2
            else -> 3
        }

        /** Linear blend of two ARGB colors; [t] is clamped to 0..1. */
        private fun mixColor(from: Int, to: Int, t: Float): Int {
            val f = t.coerceIn(0f, 1f)
            fun channel(a: Int, b: Int) = (a + (b - a) * f).toInt()
            return Color.argb(
                channel(Color.alpha(from), Color.alpha(to)),
                channel(Color.red(from), Color.red(to)),
                channel(Color.green(from), Color.green(to)),
                channel(Color.blue(from), Color.blue(to)),
            )
        }

        /**
         * Road center x and half-width (base units) at base y, following the same
         * horizon -> mid -> bottom polyline the road polygon uses.
         */
        private fun roadSpan(y: Float, horizonX: Float, midX: Float, bottomHalf: Float): Pair<Float, Float> {
            val midY = (RoadGlyph.HORIZON_Y + RoadGlyph.BASE_H) / 2f
            val midHalf = bottomHalf * 0.55f
            return if (y <= midY) {
                val f = ((y - RoadGlyph.HORIZON_Y) / (midY - RoadGlyph.HORIZON_Y)).coerceIn(0f, 1f)
                mix(horizonX, midX, f) to mix(RoadGlyph.HORIZON_HALF, midHalf, f)
            } else {
                val f = ((y - midY) / (RoadGlyph.BASE_H - midY)).coerceIn(0f, 1f)
                mix(midX, RoadGlyph.BASE_W / 2f, f) to mix(midHalf, bottomHalf, f)
            }
        }

        private fun mix(from: Float, to: Float, t: Float) = from + (to - from) * t
    }
}