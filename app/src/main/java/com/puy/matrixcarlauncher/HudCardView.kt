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

/**
 * Sci-Fi chamfered glass container card with optional slow Ambient Light RGB border flow.
 */
class HudCardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    private var theme = CarHudTheme.MATRIX_GREEN
    private var ambientFlowEnabled = true
    private var isRunning = false
    private var flowAngle = 0f
    private var phaseOffsetDeg = 0f

    private val path = Path()

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f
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

    private val frameRunnable = Runnable {
        if (isRunning && shouldAnimate()) {
            flowAngle = (flowAngle + 2.5f) % 360f
            invalidate()
        }
    }

    init {
        setWillNotDraw(false)
    }

    fun setTheme(newTheme: CarHudTheme, ambientFlow: Boolean = ambientFlowEnabled, phaseOffset: Float = phaseOffsetDeg) {
        theme = newTheme
        ambientFlowEnabled = ambientFlow
        phaseOffsetDeg = phaseOffset
        if (!shouldAnimate()) {
            removeCallbacks(frameRunnable)
        }
        invalidate()
    }

    fun startAmbient() {
        if (isRunning) return
        isRunning = true
        invalidate()
    }

    fun stopAmbient() {
        isRunning = false
        removeCallbacks(frameRunnable)
    }

    private fun shouldAnimate(): Boolean = theme.isRainbow && ambientFlowEnabled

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
        val inset = 2f

        path.reset()
        path.moveTo(inset + cut, inset)
        path.lineTo(w - inset, inset)
        path.lineTo(w - inset, h - inset - cut)
        path.lineTo(w - inset - cut, h - inset)
        path.lineTo(inset, h - inset)
        path.lineTo(inset, inset + cut)
        path.close()

        fillPaint.color = theme.panelBgColor
        canvas.drawPath(path, fillPaint)

        if (theme.isRainbow) {
            ensureShader(w, h)
            val angle = if (ambientFlowEnabled) (flowAngle + phaseOffsetDeg) else phaseOffsetDeg
            sweepMatrix.setRotate(angle, w * 0.5f, h * 0.5f)
            rainbowSweepShader?.setLocalMatrix(sweepMatrix)

            borderPaint.shader = rainbowSweepShader
            borderPaint.alpha = 155
            canvas.drawPath(path, borderPaint)
            borderPaint.shader = null
            borderPaint.alpha = 255

            cornerPaint.shader = rainbowSweepShader
        } else {
            borderPaint.color = Color.argb(
                85,
                Color.red(theme.primaryColor),
                Color.green(theme.primaryColor),
                Color.blue(theme.primaryColor)
            )
            canvas.drawPath(path, borderPaint)
            cornerPaint.shader = null
            cornerPaint.color = theme.primaryColor
        }

        val bracket = cut * 1.45f
        canvas.drawLine(inset, inset + bracket, inset, inset + cut, cornerPaint)
        canvas.drawLine(inset, inset + cut, inset + cut, inset, cornerPaint)
        canvas.drawLine(inset + cut, inset, inset + bracket, inset, cornerPaint)

        canvas.drawLine(w - inset, h - inset - bracket, w - inset, h - inset - cut, cornerPaint)
        canvas.drawLine(w - inset, h - inset - cut, w - inset - cut, h - inset, cornerPaint)
        canvas.drawLine(w - inset - cut, h - inset, w - inset - bracket, h - inset, cornerPaint)
        cornerPaint.shader = null

        super.onDraw(canvas)

        if (isRunning && shouldAnimate()) {
            postDelayed(frameRunnable, 55L) // ~18 FPS gentle flow
        }
    }

    override fun onDetachedFromWindow() {
        stopAmbient()
        super.onDetachedFromWindow()
    }
}
