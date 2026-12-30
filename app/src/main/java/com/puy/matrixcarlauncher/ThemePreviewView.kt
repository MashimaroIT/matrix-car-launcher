package com.puy.matrixcarlauncher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.view.View
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils

/**
 * Static miniature of the HUD (background + one gauge card). It is the only thing redrawn while
 * the driver drags the hue or opacity slider, so slow head units stay responsive.
 */
@SuppressLint("ViewConstructor")
class ThemePreviewView(context: Context, private val showDigits: Boolean) : View(context) {

    private var theme = CarHudTheme.MATRIX_GREEN
    private var opacityPct = 88

    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val digitFont: Typeface? = ResourcesCompat.getFont(context, R.font.orbitron_bold)
    private val rect = RectF()
    private val path = Path()

    init {
        clipToOutline = true
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(Color.rgb(4, 8, 6))
            cornerRadius = density * 10f
        }
    }

    fun show(newTheme: CarHudTheme, newOpacityPct: Int) {
        theme = newTheme
        opacityPct = newOpacityPct
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        if (theme.isTron) drawGrid(canvas, w, h) else drawRain(canvas, w, h)
        drawCard(canvas, w, h)
    }

    private fun drawRain(canvas: Canvas, w: Float, h: Float) {
        val cell = density * 10f
        textPaint.typeface = Typeface.MONOSPACE
        textPaint.textSize = cell
        val cols = (w / cell).toInt() + 1
        val rows = (h / cell).toInt() + 1
        for (c in 0 until cols) {
            val head = (c * 7 + 5) % (rows + 4)
            for (r in 0 until rows) {
                val dist = head - r
                if (dist < 0 || dist > 9) continue
                val base = if (theme.isRainbow) {
                    ColorUtils.HSLToColor(floatArrayOf((c * 24f) % 360f, 0.95f, 0.55f))
                } else {
                    theme.primaryColor
                }
                textPaint.color = if (dist == 0) theme.headColor else base
                textPaint.alpha = if (dist == 0) 200 else 165 - dist * 16
                canvas.drawText(GLYPHS, (c * 5 + r * 3) % GLYPHS.length, (c * 5 + r * 3) % GLYPHS.length + 1,
                    c * cell + cell / 2, (r + 1) * cell, textPaint)
            }
        }
    }

    private fun drawGrid(canvas: Canvas, w: Float, h: Float) {
        val horizon = h * 0.35f
        paint.style = Paint.Style.STROKE
        paint.shader = null
        paint.strokeWidth = density
        paint.color = ColorUtils.setAlphaComponent(theme.primaryColor, 120)
        canvas.drawLine(0f, horizon, w, horizon, paint)
        paint.color = ColorUtils.setAlphaComponent(theme.primaryColor, 80)
        for (i in -8..8) canvas.drawLine(w / 2 + i * w * 0.05f, horizon, w / 2 + i * w * 0.22f, h, paint)
        var step = 0.06f
        var y = horizon
        while (y < h) {
            y += h * step
            step *= 1.45f
            canvas.drawLine(0f, y, w, y, paint)
        }
        paint.strokeWidth = density * 3f
        paint.color = theme.accentColor
        canvas.drawLine(w * 0.04f, h * 0.72f, w * 0.96f, h * 0.72f, paint)
    }

    private fun drawCard(canvas: Canvas, w: Float, h: Float) {
        val mx = w * 0.14f
        val my = h * 0.12f
        val cut = minOf(w, h) * 0.09f
        path.reset()
        path.moveTo(mx + cut, my)
        path.lineTo(w - mx, my)
        path.lineTo(w - mx, h - my - cut)
        path.lineTo(w - mx - cut, h - my)
        path.lineTo(mx, h - my)
        path.lineTo(mx, my + cut)
        path.close()
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = ColorUtils.setAlphaComponent(theme.panelBgColor, opacityPct * 255 / 100)
        canvas.drawPath(path, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = density
        paint.color = theme.borderColor
        canvas.drawPath(path, paint)

        val radius = minOf(w - 2 * mx, h - 2 * my) * 0.36f
        val cx = w / 2
        val cy = h / 2 + radius * 0.12f
        rect.set(cx - radius, cy - radius, cx + radius, cy + radius)
        paint.strokeWidth = radius * 0.17f
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = Color.argb(48, 255, 255, 255)
        canvas.drawArc(rect, 145f, 250f, false, paint)
        if (theme.isRainbow) {
            paint.color = Color.WHITE
            paint.shader = SweepGradient(cx, cy, RAINBOW, null)
        } else {
            paint.color = theme.primaryColor
        }
        canvas.drawArc(rect, 145f, 130f, false, paint)
        paint.shader = null
        paint.strokeCap = Paint.Cap.BUTT

        if (showDigits) {
            textPaint.typeface = digitFont
            textPaint.color = theme.headColor
            textPaint.textSize = radius * 0.72f
            canvas.drawText("72", cx, cy + radius * 0.26f, textPaint)
        }
    }

    private companion object {
        const val GLYPHS = "ｱｲｳｴｵｶｷｸｹｺｻｼｽｾｿﾀﾁﾂﾃﾄ0123456789"
        val RAINBOW = intArrayOf(
            Color.rgb(0, 255, 130), Color.rgb(0, 229, 255), Color.rgb(155, 95, 255),
            Color.rgb(255, 70, 175), Color.rgb(255, 205, 55), Color.rgb(0, 255, 130)
        )
    }
}
