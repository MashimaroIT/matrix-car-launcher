package com.puy.matrixcarlauncher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import kotlin.math.roundToInt

/** Horizontal hue strip with an oversized thumb, sized for fingers on a car screen. */
@SuppressLint("ViewConstructor")
class HueBarView(context: Context) : View(context) {

    /** Called while dragging (finished = false) and once on release (finished = true). */
    var onHueChange: ((hue: Int, finished: Boolean) -> Unit)? = null

    var hue: Int = 0
        set(value) {
            field = value.coerceIn(0, MAX_HUE)
            invalidate()
        }

    private var hueAtDown = 0
    private val density = resources.displayMetrics.density
    private val rect = RectF()
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbRadius = density * 15f

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val stops = IntArray(25) { CarHudTheme.primaryForHue(it * MAX_HUE / 24) }
        barPaint.shader = LinearGradient(
            thumbRadius, 0f, w - thumbRadius, 0f, stops, null, Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        val cy = height / 2f
        val half = density * 9f
        rect.set(0f, cy - half, width.toFloat(), cy + half)
        canvas.drawRoundRect(rect, half, half, barPaint)

        val cx = thumbRadius + (width - 2 * thumbRadius) * hue / MAX_HUE
        thumbPaint.color = Color.WHITE
        canvas.drawCircle(cx, cy, thumbRadius, thumbPaint)
        thumbPaint.color = CarHudTheme.primaryForHue(hue)
        canvas.drawCircle(cx, cy, thumbRadius - density * 3f, thumbPaint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                if (event.actionMasked == MotionEvent.ACTION_DOWN) hueAtDown = hue
                parent?.requestDisallowInterceptTouchEvent(true)
                moveTo(event.x)
                onHueChange?.invoke(hue, false)
            }
            MotionEvent.ACTION_UP -> {
                moveTo(event.x)
                onHueChange?.invoke(hue, true)
            }
            MotionEvent.ACTION_CANCEL -> {
                hue = hueAtDown
                onHueChange?.invoke(hue, false)
            }
        }
        return true
    }

    private fun moveTo(x: Float) {
        val span = (width - 2 * thumbRadius).coerceAtLeast(1f)
        hue = ((x - thumbRadius) / span * MAX_HUE).roundToInt()
    }

    companion object {
        const val MAX_HUE = 359
    }
}
