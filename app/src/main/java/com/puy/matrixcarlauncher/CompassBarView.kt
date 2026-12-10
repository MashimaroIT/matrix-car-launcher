package com.puy.matrixcarlauncher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import androidx.core.content.res.ResourcesCompat
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Aviation/HUD-style horizontal scrolling compass tape.
 */
class CompassBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var theme = CarHudTheme.MATRIX_GREEN
    private var targetHeading = 0f
    private var displayHeading = 0f

    private val chakraTypeface: Typeface =
        ResourcesCompat.getFont(context, R.font.chakra_petch_bold) ?: Typeface.DEFAULT_BOLD

    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 2f
    }

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = chakraTypeface
        textAlign = Paint.Align.CENTER
    }

    private val pointerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val pointerPath = Path()

    fun setTheme(newTheme: CarHudTheme) {
        theme = newTheme
        invalidate()
    }

    fun setHeading(degrees: Float) {
        targetHeading = ((degrees % 360f) + 360f) % 360f
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // Shortest-arc interpolation across 0/360 boundary
        var delta = targetHeading - displayHeading
        if (delta > 180f) delta -= 360f
        if (delta < -180f) delta += 360f
        if (abs(delta) > 0.3f) {
            displayHeading = ((displayHeading + delta * 0.2f) % 360f + 360f) % 360f
            postInvalidateOnAnimation()
        } else {
            displayHeading = targetHeading
        }

        val cx = w * 0.5f
        val spanDeg = 120f
        val pxPerDeg = w / spanDeg

        val startDeg = (displayHeading - spanDeg * 0.5f).toInt() - 5
        val endDeg = (displayHeading + spanDeg * 0.5f).toInt() + 5

        labelPaint.textSize = (h * 0.42f).coerceIn(12f, 20f)

        for (d in startDeg..endDeg) {
            if (d % 5 != 0) continue
            val norm = ((d % 360) + 360) % 360
            val x = cx + (d - displayHeading) * pxPerDeg
            if (x < 0f || x > w) continue

            val isCardinal = (norm % 45 == 0)
            val isMajor = (norm % 15 == 0)
            val tickTop = if (isCardinal) h * 0.55f else if (isMajor) h * 0.65f else h * 0.75f

            tickPaint.strokeWidth = if (isCardinal) 3f else 1.5f
            tickPaint.color = if (isCardinal) theme.primaryColor else Color.argb(95, 255, 255, 255)
            canvas.drawLine(x, tickTop, x, h - 2f, tickPaint)

            if (isCardinal) {
                val label = when (norm) {
                    0 -> "N"
                    45 -> "NE"
                    90 -> "E"
                    135 -> "SE"
                    180 -> "S"
                    225 -> "SW"
                    270 -> "W"
                    315 -> "NW"
                    else -> norm.toString()
                }
                labelPaint.color = if (norm == 0) theme.headColor else Color.argb(215, 220, 240, 226)
                canvas.drawText(label, x, h * 0.44f, labelPaint)
            } else if (isMajor) {
                labelPaint.color = Color.argb(120, 200, 220, 210)
                canvas.drawText((norm / 10).roundToInt().toString(), x, h * 0.44f, labelPaint)
            }
        }

        // Center triangle pointer
        val triSize = (h * 0.22f).coerceIn(6f, 12f)
        pointerPaint.color = theme.primaryColor
        pointerPath.reset()
        pointerPath.moveTo(cx, h - triSize - 1f)
        pointerPath.lineTo(cx - triSize * 0.7f, h - 1f)
        pointerPath.lineTo(cx + triSize * 0.7f, h - 1f)
        pointerPath.close()
        canvas.drawPath(pointerPath, pointerPaint)
    }
}
