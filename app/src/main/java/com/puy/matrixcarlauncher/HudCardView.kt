package com.puy.matrixcarlauncher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.widget.FrameLayout

/**
 * Sci-Fi chamfered glass container card with glowing corner brackets.
 */
class HudCardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    private var theme = CarHudTheme.MATRIX_GREEN
    private val path = Path()

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }

    private val cornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4.5f
        strokeCap = Paint.Cap.SQUARE
    }

    init {
        setWillNotDraw(false)
    }

    fun setTheme(newTheme: CarHudTheme) {
        theme = newTheme
        invalidate()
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

        borderPaint.color = Color.argb(
            85,
            Color.red(theme.primaryColor),
            Color.green(theme.primaryColor),
            Color.blue(theme.primaryColor)
        )
        canvas.drawPath(path, borderPaint)

        // Glowing accent brackets on top-left & bottom-right corners
        cornerPaint.color = theme.primaryColor
        val bracket = cut * 1.45f
        // Top-left chamfer accent
        canvas.drawLine(inset, inset + bracket, inset, inset + cut, cornerPaint)
        canvas.drawLine(inset, inset + cut, inset + cut, inset, cornerPaint)
        canvas.drawLine(inset + cut, inset, inset + bracket, inset, cornerPaint)

        // Bottom-right chamfer accent
        canvas.drawLine(w - inset, h - inset - bracket, w - inset, h - inset - cut, cornerPaint)
        canvas.drawLine(w - inset, h - inset - cut, w - inset - cut, h - inset, cornerPaint)
        canvas.drawLine(w - inset - cut, h - inset, w - inset - bracket, h - inset, cornerPaint)

        super.onDraw(canvas)
    }
}
