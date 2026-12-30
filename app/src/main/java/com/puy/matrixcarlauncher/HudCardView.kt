package com.puy.matrixcarlauncher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.SweepGradient
import android.util.AttributeSet
import android.widget.FrameLayout
import androidx.core.graphics.ColorUtils
import kotlin.math.abs

/**
 * Sci-Fi chamfered glass container card supporting:
 * - Multi-layer Tron Neon Tube glow + white-hot core + accent brackets (zero heavy BlurMaskFilter)
 * - Synchronized Ambient Light RGB border flow
 * - Speed Limit red pulse alert override
 */
class HudCardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    private var theme = CarHudTheme.MATRIX_GREEN
    private var ambientFlowEnabled = false
    private var flowAngle = 0f
    private var phaseOffsetDeg = 0f

    private var panelAlpha = 224

    private var alertActive = false
    private var alertPulse = 0f

    private val path = Path()

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.4f
    }

    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }

    private val cornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4.5f
        strokeCap = Paint.Cap.SQUARE
    }

    private var rainbowSweepShader: SweepGradient? = null
    private val sweepMatrix = Matrix()
    private var lastW = 0f
    private var lastH = 0f

    init {
        setWillNotDraw(false)
    }

    fun setTheme(newTheme: CarHudTheme, ambientFlow: Boolean = ambientFlowEnabled, phaseOffset: Float = phaseOffsetDeg) {
        theme = newTheme
        ambientFlowEnabled = ambientFlow
        phaseOffsetDeg = phaseOffset
        invalidate()
    }

    /** Off for cards that should sit back: only the fill is drawn, no glowing edge. */
    var showFrame: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    fun setPanelOpacity(pct: Int) {
        val next = (pct.coerceIn(0, 100) * 255 + 50) / 100
        if (next != panelAlpha) {
            panelAlpha = next
            invalidate()
        }
    }

    fun setAmbientAngle(angleDeg: Float) {
        flowAngle = angleDeg
        if (theme.isRainbow && ambientFlowEnabled && !alertActive) {
            invalidate()
        }
    }

    fun setAlertState(active: Boolean, pulseFraction: Float) {
        val changed = (alertActive != active) || (active && abs(alertPulse - pulseFraction) > 0.02f)
        alertActive = active
        alertPulse = pulseFraction.coerceIn(0f, 1f)
        if (changed) invalidate()
    }

    private fun ensureShader(w: Float, h: Float) {
        if (rainbowSweepShader == null || w != lastW || h != lastH) {
            lastW = w
            lastH = h
            val colors = intArrayOf(
                Color.rgb(0, 255, 130),
                Color.rgb(0, 229, 255),
                Color.rgb(155, 95, 255),
                Color.rgb(255, 70, 175),
                Color.rgb(255, 205, 55),
                Color.rgb(0, 255, 130)
            )
            rainbowSweepShader = SweepGradient(w * 0.5f, h * 0.5f, colors, null)
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) {
            super.onDraw(canvas)
            return
        }

        val cut = (resources.displayMetrics.density * 14f).coerceAtMost(minOf(w, h) * 0.2f)
        val inset = 3f

        path.reset()
        path.moveTo(inset + cut, inset)
        path.lineTo(w - inset, inset)
        path.lineTo(w - inset, h - inset - cut)
        path.lineTo(w - inset - cut, h - inset)
        path.lineTo(inset, h - inset)
        path.lineTo(inset, inset + cut)
        path.close()

        val panelColor = ColorUtils.setAlphaComponent(theme.panelBgColor, panelAlpha)
        fillPaint.color = if (alertActive) {
            ColorUtils.blendARGB(panelColor, Color.argb(208, 42, 6, 10), 0.35f + alertPulse * 0.35f)
        } else {
            panelColor
        }
        canvas.drawPath(path, fillPaint)

        if (!showFrame && !alertActive) {
            super.onDraw(canvas)
            return
        }

        val bracket = cut * 1.45f

        if (alertActive) {
            val alertColor = ColorUtils.blendARGB(
                Color.rgb(220, 30, 48),
                Color.rgb(255, 92, 110),
                alertPulse
            )
            borderPaint.shader = null
            borderPaint.color = alertColor
            borderPaint.alpha = (170 + alertPulse * 85).toInt().coerceIn(0, 255)
            borderPaint.strokeWidth = 3.2f
            canvas.drawPath(path, borderPaint)
            borderPaint.alpha = 255
            borderPaint.strokeWidth = 2.4f

            cornerPaint.shader = null
            cornerPaint.color = alertColor
            drawCorners(canvas, w, h, inset, cut, bracket, cornerPaint, cornerPaint)
        } else if (theme.isTron) {
            val p = theme.primaryColor
            val pR = Color.red(p)
            val pG = Color.green(p)
            val pB = Color.blue(p)

            // 1. Soft outer neon tube halo
            borderPaint.shader = null
            borderPaint.color = Color.argb(46, pR, pG, pB)
            borderPaint.strokeWidth = 9.5f
            canvas.drawPath(path, borderPaint)

            // 2. Bright neon tube body
            borderPaint.color = Color.argb(215, pR, pG, pB)
            borderPaint.strokeWidth = 3.2f
            canvas.drawPath(path, borderPaint)

            // 3. Crisp hot core
            corePaint.color = theme.edgeColor
            corePaint.alpha = 235
            corePaint.strokeWidth = 1.25f
            canvas.drawPath(path, corePaint)
            corePaint.alpha = 255

            // Bright corners; Tron Ares keeps them red because white edges wash the red out
            borderPaint.strokeWidth = 2.4f
            cornerPaint.shader = null
            cornerPaint.color = theme.edgeColor
            corePaint.color = ColorUtils.blendARGB(theme.primaryColor, theme.edgeColor, 0.72f)
            corePaint.strokeWidth = 4.5f
            corePaint.strokeCap = Paint.Cap.SQUARE
            drawCorners(canvas, w, h, inset, cut, bracket, cornerPaint, corePaint)
            corePaint.strokeCap = Paint.Cap.BUTT
        } else if (theme.isRainbow) {
            ensureShader(w, h)
            val angle = if (ambientFlowEnabled) (flowAngle + phaseOffsetDeg) else phaseOffsetDeg
            sweepMatrix.setRotate(angle, w * 0.5f, h * 0.5f)
            rainbowSweepShader?.setLocalMatrix(sweepMatrix)

            borderPaint.shader = rainbowSweepShader
            borderPaint.alpha = 155
            borderPaint.strokeWidth = 2.4f
            canvas.drawPath(path, borderPaint)
            borderPaint.shader = null
            borderPaint.alpha = 255

            cornerPaint.shader = rainbowSweepShader
            drawCorners(canvas, w, h, inset, cut, bracket, cornerPaint, cornerPaint)
        } else {
            borderPaint.shader = null
            borderPaint.color = Color.argb(
                85,
                Color.red(theme.primaryColor),
                Color.green(theme.primaryColor),
                Color.blue(theme.primaryColor)
            )
            borderPaint.strokeWidth = 2.4f
            canvas.drawPath(path, borderPaint)
            cornerPaint.shader = null
            cornerPaint.color = theme.primaryColor
            drawCorners(canvas, w, h, inset, cut, bracket, cornerPaint, cornerPaint)
        }

        cornerPaint.shader = null
        super.onDraw(canvas)
    }

    private fun drawCorners(
        canvas: Canvas,
        w: Float,
        h: Float,
        inset: Float,
        cut: Float,
        bracket: Float,
        tlPaint: Paint,
        brPaint: Paint
    ) {
        canvas.drawLine(inset, inset + bracket, inset, inset + cut, tlPaint)
        canvas.drawLine(inset, inset + cut, inset + cut, inset, tlPaint)
        canvas.drawLine(inset + cut, inset, inset + bracket, inset, tlPaint)

        canvas.drawLine(w - inset, h - inset - bracket, w - inset, h - inset - cut, brPaint)
        canvas.drawLine(w - inset, h - inset - cut, w - inset - cut, h - inset, brPaint)
        canvas.drawLine(w - inset - cut, h - inset, w - inset - bracket, h - inset, brPaint)
    }
}
