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
import androidx.core.graphics.ColorUtils

/**
 * Rounded solid dark dock button supporting:
 * - Tron Neon multi-layer tube border + white-hot core + bottom light rail
 * - Synchronized Ambient Light RGB border flow
 */
class HudDockButton @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    private var theme = CarHudTheme.MATRIX_GREEN
    private var ambientFlowEnabled = false
    private var borderless = false
    private var flowAngle = 0f
    private var phaseOffsetDeg = 0f

    private val rect = RectF()
    private val density = resources.displayMetrics.density
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(222, 8, 16, 11)
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density * 1.4f
    }
    private val neonCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val pressedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private var rainbowSweepShader: SweepGradient? = null
    private val sweepMatrix = Matrix()
    private var lastW = 0f
    private var lastH = 0f

    init {
        setWillNotDraw(false)
    }

    fun setTheme(newTheme: CarHudTheme, ambientFlow: Boolean, phaseOffset: Float) {
        theme = newTheme
        ambientFlowEnabled = ambientFlow
        phaseOffsetDeg = phaseOffset
        invalidate()
    }

    fun setBorderless(enabled: Boolean) {
        if (borderless != enabled) {
            borderless = enabled
            invalidate()
        }
    }

    fun setAmbientAngle(angleDeg: Float) {
        flowAngle = angleDeg
        if (theme.isRainbow && ambientFlowEnabled) {
            invalidate()
        }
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

    override fun dispatchSetPressed(pressed: Boolean) {
        super.dispatchSetPressed(pressed)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w > 0f && h > 0f) {
            val inset = density * 2.2f
            val corner = density * 14f
            rect.set(inset, inset, w - inset, h - inset)

            if (borderless) {
                if (isPressed) {
                    pressedPaint.color = ColorUtils.setAlphaComponent(theme.primaryColor, 48)
                    canvas.drawRoundRect(rect, corner, corner, pressedPaint)
                }
                super.onDraw(canvas)
                return
            }

            bgPaint.color = when {
                theme.isTron -> theme.panelBgColor
                theme.isRainbow -> Color.argb(226, 7, 11, 18)
                else -> Color.argb(222, 8, 16, 11)
            }
            canvas.drawRoundRect(rect, corner, corner, bgPaint)

            if (isPressed) {
                pressedPaint.color = ColorUtils.setAlphaComponent(theme.primaryColor, 48)
                canvas.drawRoundRect(rect, corner, corner, pressedPaint)
            }

            if (theme.isTron) {
                val p = theme.primaryColor
                val pR = Color.red(p)
                val pG = Color.green(p)
                val pB = Color.blue(p)

                borderPaint.shader = null
                borderPaint.color = Color.argb(52, pR, pG, pB)
                borderPaint.strokeWidth = density * 4.0f
                canvas.drawRoundRect(rect, corner, corner, borderPaint)

                borderPaint.color = Color.argb(225, pR, pG, pB)
                borderPaint.strokeWidth = density * 1.6f
                canvas.drawRoundRect(rect, corner, corner, borderPaint)

                neonCorePaint.color = theme.edgeColor
                neonCorePaint.strokeWidth = density * 0.7f
                canvas.drawRoundRect(rect, corner, corner, neonCorePaint)

                // Monochrome Tron bottom light rail (ice-white highlight)
                neonCorePaint.color = ColorUtils.blendARGB(theme.primaryColor, theme.edgeColor, 0.75f)
                neonCorePaint.strokeWidth = density * 1.8f
                canvas.drawLine(w * 0.24f, h - inset, w * 0.76f, h - inset, neonCorePaint)
            } else if (theme.isRainbow) {
                ensureShader(w, h)
                val angle = if (ambientFlowEnabled) (flowAngle + phaseOffsetDeg) else phaseOffsetDeg
                sweepMatrix.setRotate(angle, w * 0.5f, h * 0.5f)
                rainbowSweepShader?.setLocalMatrix(sweepMatrix)
                borderPaint.shader = rainbowSweepShader
                borderPaint.strokeWidth = density * 1.4f
                borderPaint.alpha = 200
                canvas.drawRoundRect(rect, corner, corner, borderPaint)
                borderPaint.shader = null
                borderPaint.alpha = 255
            } else {
                borderPaint.shader = null
                borderPaint.strokeWidth = density * 1.4f
                borderPaint.color = theme.borderColor
                canvas.drawRoundRect(rect, corner, corner, borderPaint)
            }
        }

        super.onDraw(canvas)
    }
}
