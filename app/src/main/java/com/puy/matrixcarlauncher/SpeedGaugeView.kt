package com.puy.matrixcarlauncher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import androidx.core.content.res.ResourcesCompat
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Sci-Fi EV-style circular arc GPS speedometer gauge with tick marks and animated needle/arc.
 */
class SpeedGaugeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var theme = CarHudTheme.MATRIX_GREEN
    private var targetSpeedKmh = 0f
    private var displaySpeedKmh = 0f
    private val maxSpeedKmh = 160f

    private val orbitronTypeface: Typeface =
        ResourcesCompat.getFont(context, R.font.orbitron_bold) ?: Typeface.MONOSPACE

    private val chakraTypeface: Typeface =
        ResourcesCompat.getFont(context, R.font.chakra_petch_medium) ?: Typeface.DEFAULT_BOLD

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.argb(38, 255, 255, 255)
    }

    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val speedTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = orbitronTypeface
        textAlign = Paint.Align.CENTER
        color = Color.WHITE
    }

    private val unitTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = chakraTypeface
        textAlign = Paint.Align.CENTER
        color = Color.argb(180, 210, 230, 218)
    }

    private val scaleTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = chakraTypeface
        textAlign = Paint.Align.CENTER
        color = Color.argb(135, 190, 210, 200)
    }

    private val arcBounds = RectF()
    private var rainbowShader: SweepGradient? = null
    private val rainbowMatrix = Matrix()
    private var lastShaderW = 0
    private var lastShaderH = 0
    private val hsvScratch = FloatArray(3)

    fun setTheme(newTheme: CarHudTheme) {
        theme = newTheme
        invalidate()
    }

    private fun ensureRainbowShader(cx: Float, cy: Float) {
        if (rainbowShader != null && width == lastShaderW && height == lastShaderH) return
        lastShaderW = width
        lastShaderH = height
        val colors = intArrayOf(
            Color.rgb(0, 255, 110),
            Color.rgb(0, 229, 255),
            Color.rgb(120, 110, 255),
            Color.rgb(255, 65, 185),
            Color.rgb(255, 210, 60),
            Color.rgb(0, 255, 110)
        )
        val sg = SweepGradient(cx, cy, colors, null)
        rainbowMatrix.setRotate(140f, cx, cy)
        sg.setLocalMatrix(rainbowMatrix)
        rainbowShader = sg
    }

    fun setSpeedKmh(kmh: Float) {
        targetSpeedKmh = kmh.coerceIn(0f, maxSpeedKmh)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // Smooth interpolation towards current GPS speed
        val diff = targetSpeedKmh - displaySpeedKmh
        if (abs(diff) > 0.25f) {
            displaySpeedKmh += diff * 0.22f
            postInvalidateOnAnimation()
        } else {
            displaySpeedKmh = targetSpeedKmh
        }

        val cx = w * 0.5f
        val cy = h * 0.56f
        val radius = min(w, h) * 0.45f
        val stroke = (radius * 0.11f).coerceIn(10f, 24f)

        trackPaint.strokeWidth = stroke
        arcPaint.strokeWidth = stroke
        glowPaint.strokeWidth = stroke * 1.9f

        arcBounds.set(cx - radius, cy - radius, cx + radius, cy + radius)

        val startAngle = 145f
        val totalSweep = 250f
        val fraction = (displaySpeedKmh / maxSpeedKmh).coerceIn(0f, 1f)
        val activeSweep = totalSweep * fraction

        // Outer track
        canvas.drawArc(arcBounds, startAngle, totalSweep, false, trackPaint)

        // Tick marks inside the arc
        val tickCount = 32
        val innerR = radius - stroke * 0.95f
        val majorLen = stroke * 0.72f
        val minorLen = stroke * 0.42f

        for (i in 0..tickCount) {
            val tickFrac = i / tickCount.toFloat()
            val deg = startAngle + totalSweep * tickFrac
            val rad = Math.toRadians(deg.toDouble())
            val isMajor = (i % 4 == 0)
            val len = if (isMajor) majorLen else minorLen

            val x1 = cx + (innerR - len) * cos(rad).toFloat()
            val y1 = cy + (innerR - len) * sin(rad).toFloat()
            val x2 = cx + innerR * cos(rad).toFloat()
            val y2 = cy + innerR * sin(rad).toFloat()

            val lit = tickFrac <= fraction + 0.01f
            tickPaint.strokeWidth = if (isMajor) 3f else 1.5f
            tickPaint.color = if (lit) {
                if (theme.isRainbow) {
                    hsvScratch[0] = (140f + tickFrac * 260f) % 360f
                    hsvScratch[1] = 0.9f
                    hsvScratch[2] = 1.0f
                    Color.HSVToColor(hsvScratch)
                } else {
                    theme.primaryColor
                }
            } else {
                Color.argb(65, 255, 255, 255)
            }
            canvas.drawLine(x1, y1, x2, y2, tickPaint)

            if (isMajor && i % 8 == 0) {
                val labelSpeed = ((i / tickCount.toFloat()) * maxSpeedKmh).roundToInt()
                scaleTextPaint.textSize = (radius * 0.14f).coerceIn(12f, 20f)
                val lr = innerR - majorLen - scaleTextPaint.textSize * 0.85f
                val lx = cx + lr * cos(rad).toFloat()
                val ly = cy + lr * sin(rad).toFloat() + scaleTextPaint.textSize * 0.35f
                canvas.drawText(labelSpeed.toString(), lx, ly, scaleTextPaint)
            }
        }

        // Glow + Active Progress Arc
        if (activeSweep > 1f) {
            if (theme.isRainbow) {
                ensureRainbowShader(cx, cy)
                glowPaint.shader = rainbowShader
                glowPaint.alpha = 85
                canvas.drawArc(arcBounds, startAngle, activeSweep, false, glowPaint)
                glowPaint.shader = null
                glowPaint.alpha = 255

                arcPaint.shader = rainbowShader
                canvas.drawArc(arcBounds, startAngle, activeSweep, false, arcPaint)
                arcPaint.shader = null
            } else {
                glowPaint.color = Color.argb(
                    65,
                    Color.red(theme.primaryColor),
                    Color.green(theme.primaryColor),
                    Color.blue(theme.primaryColor)
                )
                canvas.drawArc(arcBounds, startAngle, activeSweep, false, glowPaint)

                arcPaint.color = theme.primaryColor
                canvas.drawArc(arcBounds, startAngle, activeSweep, false, arcPaint)
            }
        }

        // Center Speed Readout
        speedTextPaint.textSize = (radius * 0.64f).coerceIn(42f, 112f)
        speedTextPaint.color = theme.headColor
        val speedStr = displaySpeedKmh.roundToInt().toString()
        canvas.drawText(speedStr, cx, cy + speedTextPaint.textSize * 0.25f, speedTextPaint)

        unitTextPaint.textSize = (radius * 0.18f).coerceIn(14f, 26f)
        canvas.drawText("KM/H", cx, cy + speedTextPaint.textSize * 0.25f + unitTextPaint.textSize * 1.35f, unitTextPaint)
    }
}
