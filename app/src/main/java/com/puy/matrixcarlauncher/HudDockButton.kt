package com.puy.matrixcarlauncher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.util.AttributeSet
import android.widget.LinearLayout

/**
 * Rounded solid dark dock button that supports synchronized Ambient Light RGB border flow.
 */
class HudDockButton @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    private var theme = CarHudTheme.MATRIX_GREEN
    private var ambientFlowEnabled = true
    private var isRunning = false
    private var flowAngle = 0f
    private var phaseOffsetDeg = 0f

    private val rect = RectF()
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(222, 8, 16, 11)
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = resources.displayMetrics.density * 1.4f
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

    fun setTheme(newTheme: CarHudTheme, ambientFlow: Boolean, phaseOffset: Float) {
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
        if (w > 0f && h > 0f) {
            val inset = borderPaint.strokeWidth * 0.6f
            val corner = resources.displayMetrics.density * 14f
            rect.set(inset, inset, w - inset, h - inset)

            bgPaint.color = if (theme.isRainbow) Color.argb(226, 7, 11, 18) else Color.argb(222, 8, 16, 11)
            canvas.drawRoundRect(rect, corner, corner, bgPaint)

            if (theme.isRainbow) {
                ensureShader(w, h)
                val angle = if (ambientFlowEnabled) (flowAngle + phaseOffsetDeg) else phaseOffsetDeg
                sweepMatrix.setRotate(angle, w * 0.5f, h * 0.5f)
                rainbowSweepShader?.setLocalMatrix(sweepMatrix)
                borderPaint.shader = rainbowSweepShader
                borderPaint.alpha = 200
                canvas.drawRoundRect(rect, corner, corner, borderPaint)
                borderPaint.shader = null
                borderPaint.alpha = 255
            } else {
                borderPaint.shader = null
                borderPaint.color = theme.borderColor
                canvas.drawRoundRect(rect, corner, corner, borderPaint)
            }
        }

        super.onDraw(canvas)

        if (isRunning && shouldAnimate()) {
            postDelayed(frameRunnable, 55L)
        }
    }

    override fun onDetachedFromWindow() {
        stopAmbient()
        super.onDetachedFromWindow()
    }
}
