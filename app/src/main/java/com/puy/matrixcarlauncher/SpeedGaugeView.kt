package com.puy.matrixcarlauncher

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Sci-Fi EV-style circular arc GPS speedometer gauge (km/h) with:
 * - playStartupSweep(): smooth 1.3s ignition gauge sweep that never mutates target telemetry
 * - Speed limit alert pulse mode
 */
class SpeedGaugeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var theme = CarHudTheme.MATRIX_GREEN
    private var targetSpeedKmh = 0f
    private var displaySpeedKmh = 0f
    private var displayedTextSpeed = 0
    private var lastDrawMs = 0L
    private val maxSpeedKmh = 160f

    private var isSweeping = false
    private var sweepFraction = 0f
    private var sweepAnimator: ValueAnimator? = null

    private var isOverSpeed = false
    private var alertPulse = 0f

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

    fun setSpeedKmh(kmh: Float) {
        targetSpeedKmh = kmh.coerceIn(0f, maxSpeedKmh)
        if (!isSweeping) {
            invalidate()
        }
    }

    fun setOverSpeedAlert(overSpeed: Boolean, pulseFraction: Float) {
        val changed = (isOverSpeed != overSpeed) || (overSpeed && abs(alertPulse - pulseFraction) > 0.02f)
        isOverSpeed = overSpeed
        alertPulse = pulseFraction.coerceIn(0f, 1f)
        if (changed) invalidate()
    }

    /**
     * Plays a smooth 1.3s ignition gauge sweep from 0 -> full scale -> current GPS speed.
     * Safe against incoming GPS updates and never alters MAX SPEED or Trip Computer.
     */
    fun playStartupSweep() {
        sweepAnimator?.cancel()
        isSweeping = true
        sweepFraction = 0f

        sweepAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1300L
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                val restFraction = (targetSpeedKmh / maxSpeedKmh).coerceIn(0f, 1f)
                sweepFraction = if (t < 0.48f) {
                    val u = (t / 0.48f).coerceIn(0f, 1f)
                    1f - (1f - u) * (1f - u)
                } else {
                    val u = ((t - 0.48f) / 0.52f).coerceIn(0f, 1f)
                    val smooth = u * u * (3f - 2f * u)
                    1f + (restFraction - 1f) * smooth
                }
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    isSweeping = false
                    displaySpeedKmh = targetSpeedKmh
                    invalidate()
                }

                override fun onAnimationCancel(animation: Animator) {
                    isSweeping = false
                    displaySpeedKmh = targetSpeedKmh
                }
            })
            start()
        }
    }

    fun cancelStartupSweep() {
        sweepAnimator?.cancel()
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

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val nowMs = SystemClock.uptimeMillis()
        val dt = if (lastDrawMs == 0L) 0.016f else ((nowMs - lastDrawMs) / 1000f).coerceIn(0.004f, 0.05f)
        lastDrawMs = nowMs

        val shownSpeed: Float
        val fraction: Float
        if (isSweeping) {
            fraction = sweepFraction.coerceIn(0f, 1f)
            shownSpeed = fraction * maxSpeedKmh
            displayedTextSpeed = shownSpeed.roundToInt()
        } else {
            val diff = targetSpeedKmh - displaySpeedKmh
            if (abs(diff) > 0.08f) {
                // Time-based glide: ~0.26s tau bridges 1 Hz GPS smoothly without stop-start jumps;
                // drops to ~0.14s tau on sudden braking or rapid acceleration (>10 km/h change).
                val tau = if (abs(diff) > 10f) 0.14f else 0.26f
                val alpha = 1f - exp(-dt / tau)
                displaySpeedKmh += diff * alpha
                postInvalidateOnAnimation()
            } else {
                displaySpeedKmh = targetSpeedKmh
            }
            shownSpeed = displaySpeedKmh
            fraction = (displaySpeedKmh / maxSpeedKmh).coerceIn(0f, 1f)

            if (targetSpeedKmh == 0f && displaySpeedKmh < 0.4f) {
                displayedTextSpeed = 0
            } else if (abs(displaySpeedKmh - displayedTextSpeed) >= 0.62f) {
                displayedTextSpeed = displaySpeedKmh.roundToInt()
            }
        }

        val cx = w * 0.5f
        val cy = h * 0.56f
        val radius = min(w, h) * 0.45f
        val stroke = (radius * 0.11f).coerceIn(8f, 24f)

        trackPaint.strokeWidth = stroke
        arcPaint.strokeWidth = stroke
        glowPaint.strokeWidth = stroke * 1.9f

        arcBounds.set(cx - radius, cy - radius, cx + radius, cy + radius)

        val startAngle = 145f
        val totalSweep = 250f
        val activeSweep = totalSweep * fraction

        val alertActive = isOverSpeed && !isSweeping
        val alertPrimary = ColorUtils.blendARGB(
            Color.rgb(255, 38, 56),
            Color.rgb(255, 115, 128),
            alertPulse
        )

        // Subtle Tron Identity Disc inner ring
        if (theme.isTron && !alertActive) {
            tickPaint.strokeWidth = 2.0f
            tickPaint.color = Color.argb(
                44,
                Color.red(theme.primaryColor),
                Color.green(theme.primaryColor),
                Color.blue(theme.primaryColor)
            )
            canvas.drawCircle(cx, cy, radius * 0.72f, tickPaint)
        }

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
                when {
                    alertActive -> alertPrimary
                    theme.isRainbow -> {
                        hsvScratch[0] = (140f + tickFrac * 260f) % 360f
                        hsvScratch[1] = 0.9f
                        hsvScratch[2] = 1.0f
                        Color.HSVToColor(hsvScratch)
                    }
                    else -> theme.primaryColor
                }
            } else {
                Color.argb(65, 255, 255, 255)
            }
            canvas.drawLine(x1, y1, x2, y2, tickPaint)

            if (isMajor && i % 8 == 0) {
                val labelSpeed = ((i / tickCount.toFloat()) * maxSpeedKmh).roundToInt()
                scaleTextPaint.textSize = (radius * 0.14f).coerceIn(10f, 20f)
                val lr = innerR - majorLen - scaleTextPaint.textSize * 0.85f
                val lx = cx + lr * cos(rad).toFloat()
                val ly = cy + lr * sin(rad).toFloat() + scaleTextPaint.textSize * 0.35f
                canvas.drawText(labelSpeed.toString(), lx, ly, scaleTextPaint)
            }
        }

        // Glow + Active Progress Arc
        if (activeSweep > 1f) {
            if (alertActive) {
                glowPaint.shader = null
                glowPaint.color = Color.argb((70 + alertPulse * 75).roundToInt(), 255, 32, 52)
                canvas.drawArc(arcBounds, startAngle, activeSweep, false, glowPaint)

                arcPaint.shader = null
                arcPaint.color = alertPrimary
                canvas.drawArc(arcBounds, startAngle, activeSweep, false, arcPaint)
            } else if (theme.isRainbow) {
                ensureRainbowShader(cx, cy)
                glowPaint.shader = rainbowShader
                glowPaint.alpha = 85
                canvas.drawArc(arcBounds, startAngle, activeSweep, false, glowPaint)
                glowPaint.shader = null
                glowPaint.alpha = 255

                arcPaint.shader = rainbowShader
                canvas.drawArc(arcBounds, startAngle, activeSweep, false, arcPaint)
                arcPaint.shader = null
            } else if (theme.isTron) {
                glowPaint.shader = null
                glowPaint.color = Color.argb(
                    82,
                    Color.red(theme.primaryColor),
                    Color.green(theme.primaryColor),
                    Color.blue(theme.primaryColor)
                )
                canvas.drawArc(arcBounds, startAngle, activeSweep, false, glowPaint)

                arcPaint.shader = null
                arcPaint.color = theme.primaryColor
                canvas.drawArc(arcBounds, startAngle, activeSweep, false, arcPaint)

                // White-hot neon core inside the Tron speed arc
                arcPaint.strokeWidth = (stroke * 0.32f).coerceIn(2.5f, 7f)
                arcPaint.color = theme.headColor
                canvas.drawArc(arcBounds, startAngle, activeSweep, false, arcPaint)
                arcPaint.strokeWidth = stroke
            } else {
                glowPaint.shader = null
                glowPaint.color = Color.argb(
                    65,
                    Color.red(theme.primaryColor),
                    Color.green(theme.primaryColor),
                    Color.blue(theme.primaryColor)
                )
                canvas.drawArc(arcBounds, startAngle, activeSweep, false, glowPaint)

                arcPaint.shader = null
                arcPaint.color = theme.primaryColor
                canvas.drawArc(arcBounds, startAngle, activeSweep, false, arcPaint)
            }
        }

        // Center Speed Readout
        speedTextPaint.textSize = (radius * 0.64f).coerceIn(34f, 112f)
        speedTextPaint.color = if (alertActive) {
            ColorUtils.blendARGB(Color.rgb(255, 70, 86), Color.WHITE, alertPulse * 0.35f)
        } else {
            theme.headColor
        }
        val speedStr = displayedTextSpeed.toString()
        canvas.drawText(speedStr, cx, cy + speedTextPaint.textSize * 0.25f, speedTextPaint)

        unitTextPaint.textSize = (radius * 0.18f).coerceIn(11f, 26f)
        unitTextPaint.color = if (alertActive) {
            Color.rgb(255, 130, 140)
        } else {
            Color.argb(180, 210, 230, 218)
        }
        canvas.drawText(
            context.getString(R.string.speed_unit_kmh_upper),
            cx,
            cy + speedTextPaint.textSize * 0.25f + unitTextPaint.textSize * 1.35f,
            unitTextPaint
        )
    }

    override fun onDetachedFromWindow() {
        sweepAnimator?.cancel()
        sweepAnimator = null
        super.onDetachedFromWindow()
    }
}
