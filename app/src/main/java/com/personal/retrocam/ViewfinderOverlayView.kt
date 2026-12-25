package com.personal.retrocam

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.View
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

class ViewfinderOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var showGrid: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    var showLeveller: Boolean = false
        set(value) {
            field = value
            if (!value) {
                wasLevel = false
            }
            invalidate()
        }

    // Disabled automatically while recording video so the mic doesn't pick up haptic clicks
    var hapticsEnabled: Boolean = true

    private var isFlatMode: Boolean = false
    private var tiltDegrees: Float = 0f
    private var flatOffsetX: Float = 0f
    private var flatOffsetY: Float = 0f
    private var wasLevel: Boolean = false

    private val nothingRed = Color.parseColor("#D71921")

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(105, 255, 255, 255)
        strokeWidth = dpToPx(1f)
        style = Paint.Style.STROKE
    }

    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(95, 0, 0, 0)
        strokeWidth = dpToPx(3.5f)
        strokeCap = Paint.Cap.ROUND
        style = Paint.Style.STROKE
    }

    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(165, 255, 255, 255)
        strokeWidth = dpToPx(1.5f)
        strokeCap = Paint.Cap.ROUND
        style = Paint.Style.STROKE
    }

    private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = dpToPx(1.75f)
        strokeCap = Paint.Cap.ROUND
        style = Paint.Style.STROKE
    }

    fun updateAccelerometer(x: Float, y: Float, z: Float) {
        val g = hypot(hypot(x, y), z)
        if (g < 1f) return

        val nx = x / g
        val ny = y / g
        val nz = z / g

        // Switch to top-down / flat-lay crosshair mode when pointed nearly straight down or up
        val flatThreshold = if (isFlatMode) 0.78f else 0.86f
        isFlatMode = abs(nz) > flatThreshold

        val isNowLevel: Boolean
        if (isFlatMode) {
            flatOffsetX += (nx - flatOffsetX) * 0.22f
            flatOffsetY += (ny - flatOffsetY) * 0.22f
            isNowLevel = hypot(flatOffsetX, flatOffsetY) <= 0.025f
        } else {
            val rawDegrees = Math.toDegrees(atan2(nx.toDouble(), ny.toDouble())).toFloat()
            val diff = normalizeAngle(rawDegrees - tiltDegrees)
            tiltDegrees = normalizeAngle(tiltDegrees + diff * 0.24f)

            val nearestCardinal = (tiltDegrees / 90f).roundToInt() * 90f
            val delta = normalizeAngle(tiltDegrees - nearestCardinal)
            isNowLevel = abs(delta) <= 1.2f
        }

        if (isNowLevel && !wasLevel && showLeveller && hapticsEnabled) {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
        wasLevel = isNowLevel

        if (showLeveller) {
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        if (showGrid) {
            drawRuleOfThirdsGrid(canvas, w, h)
        }

        if (showLeveller) {
            if (isFlatMode) {
                drawFlatLayCrosshair(canvas, w, h)
            } else {
                drawNothingHorizonLevel(canvas, w, h)
            }
        }
    }

    private fun drawRuleOfThirdsGrid(canvas: Canvas, w: Float, h: Float) {
        val x1 = w / 3f
        val x2 = w * 2f / 3f
        val y1 = h / 3f
        val y2 = h * 2f / 3f

        canvas.drawLine(x1, 0f, x1, h, gridPaint)
        canvas.drawLine(x2, 0f, x2, h, gridPaint)
        canvas.drawLine(0f, y1, w, y1, gridPaint)
        canvas.drawLine(0f, y2, w, y2, gridPaint)
    }

    private fun drawNothingHorizonLevel(canvas: Canvas, w: Float, h: Float) {
        val cx = w / 2f
        val cy = h / 2f

        val nearestCardinal = (tiltDegrees / 90f).roundToInt() * 90f
        val deltaFromLevel = normalizeAngle(tiltDegrees - nearestCardinal)
        val isLevel = abs(deltaFromLevel) <= 1.2f

        val innerHalf = dpToPx(38f)
        val outerStart = dpToPx(46f)
        val outerEnd = dpToPx(64f)

        if (isLevel) {
            // Snapped level: merges into one clean unbroken Nothing Red line
            activePaint.color = nothingRed
            canvas.drawLine(cx - outerEnd, cy, cx + outerEnd, cy, shadowPaint)
            canvas.drawLine(cx - outerEnd, cy, cx + outerEnd, cy, activePaint)
        } else {
            // Off-level: crisp white side reference ticks + rotating center bar
            guidePaint.color = Color.argb(165, 255, 255, 255)
            activePaint.color = Color.WHITE

            // Left & right fixed reference ticks
            canvas.drawLine(cx - outerEnd, cy, cx - outerStart, cy, shadowPaint)
            canvas.drawLine(cx + outerStart, cy, cx + outerEnd, cy, shadowPaint)
            canvas.drawLine(cx - outerEnd, cy, cx - outerStart, cy, guidePaint)
            canvas.drawLine(cx + outerStart, cy, cx + outerEnd, cy, guidePaint)

            // Rotating center horizon bar
            canvas.save()
            canvas.rotate(-deltaFromLevel, cx, cy)
            canvas.drawLine(cx - innerHalf, cy, cx + innerHalf, cy, shadowPaint)
            canvas.drawLine(cx - innerHalf, cy, cx + innerHalf, cy, activePaint)
            canvas.restore()
        }
    }

    private fun drawFlatLayCrosshair(canvas: Canvas, w: Float, h: Float) {
        val cx = w / 2f
        val cy = h / 2f
        val arm = dpToPx(14f)
        val maxShift = dpToPx(48f)

        val isLevel = hypot(flatOffsetX, flatOffsetY) <= 0.025f

        if (isLevel) {
            // Snapped flat: single unified Nothing Red crosshair
            activePaint.color = nothingRed
            drawCross(canvas, cx, cy, arm, shadowPaint)
            drawCross(canvas, cx, cy, arm, activePaint)
        } else {
            // Fixed center reference crosshair (muted white)
            guidePaint.color = Color.argb(150, 255, 255, 255)
            drawCross(canvas, cx, cy, arm, shadowPaint)
            drawCross(canvas, cx, cy, arm, guidePaint)

            // Moving tilt crosshair (bright white)
            val dx = (flatOffsetX * dpToPx(110f)).coerceIn(-maxShift, maxShift)
            val dy = (-flatOffsetY * dpToPx(110f)).coerceIn(-maxShift, maxShift)
            activePaint.color = Color.WHITE
            drawCross(canvas, cx + dx, cy + dy, arm, shadowPaint)
            drawCross(canvas, cx + dx, cy + dy, arm, activePaint)
        }
    }

    private fun drawCross(canvas: Canvas, cx: Float, cy: Float, arm: Float, paint: Paint) {
        canvas.drawLine(cx - arm, cy, cx + arm, cy, paint)
        canvas.drawLine(cx, cy - arm, cx, cy + arm, paint)
    }

    private fun normalizeAngle(angle: Float): Float {
        var a = angle % 360f
        if (a > 180f) a -= 360f
        if (a < -180f) a += 360f
        return a
    }

    private fun dpToPx(dp: Float): Float {
        return dp * resources.displayMetrics.density
    }
}