package com.puy.matrixcarlauncher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.abs
import kotlin.random.Random

/**
 * Animated HUD audio spectrum visualizer that runs smoothly only while music is active.
 */
class AudioSpectrumView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val barCount = 18
    private val currentHeights = FloatArray(barCount) { 0.12f }
    private val targetHeights = FloatArray(barCount) { 0.12f }
    private val random = Random(SystemClock.uptimeMillis())

    private var theme = CarHudTheme.MATRIX_GREEN
    private var playing = false
    private var running = false
    private var lastRetargetMs = 0L

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val capPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val rect = RectF()

    private val frameRunnable = Runnable {
        if (running) invalidate()
    }

    fun setTheme(newTheme: CarHudTheme) {
        theme = newTheme
        invalidate()
    }

    fun setPlaying(isPlaying: Boolean) {
        if (playing == isPlaying) return
        playing = isPlaying
        if (!playing) {
            for (i in 0 until barCount) {
                targetHeights[i] = 0.08f
            }
        }
        invalidate()
    }

    fun start() {
        if (running) return
        running = true
        invalidate()
    }

    fun stop() {
        running = false
        removeCallbacks(frameRunnable)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val now = SystemClock.uptimeMillis()
        if (playing && now - lastRetargetMs > 120L) {
            lastRetargetMs = now
            for (i in 0 until barCount) {
                // Higher energy toward the center bars
                val centerBias = 1f - abs(i - (barCount - 1) * 0.5f) / (barCount * 0.65f)
                targetHeights[i] = (0.18f + random.nextFloat() * 0.78f * centerBias).coerceIn(0.12f, 0.96f)
            }
        }

        var stillAnimating = playing
        for (i in 0 until barCount) {
            val diff = targetHeights[i] - currentHeights[i]
            if (abs(diff) > 0.01f) {
                currentHeights[i] += diff * 0.30f
                stillAnimating = true
            } else {
                currentHeights[i] = targetHeights[i]
            }
        }

        val totalSlot = w / barCount
        val barW = (totalSlot * 0.62f).coerceAtLeast(4f)
        val gap = (totalSlot - barW) * 0.5f
        val radius = barW * 0.35f

        val pR = Color.red(theme.primaryColor)
        val pG = Color.green(theme.primaryColor)
        val pB = Color.blue(theme.primaryColor)

        for (i in 0 until barCount) {
            val level = currentHeights[i]
            val barH = (h * level).coerceAtLeast(6f)
            val left = i * totalSlot + gap
            val top = h - barH

            val alpha = if (playing) (105 + level * 140).toInt().coerceIn(0, 255) else 55
            barPaint.color = Color.argb(alpha, pR, pG, pB)
            rect.set(left, top, left + barW, h)
            canvas.drawRoundRect(rect, radius, radius, barPaint)

            if (playing) {
                capPaint.color = theme.headColor
                rect.set(left, top, left + barW, (top + 3.5f).coerceAtMost(h))
                canvas.drawRoundRect(rect, radius, radius, capPaint)
            }
        }

        if (running && stillAnimating) {
            postDelayed(frameRunnable, 42L) // ~24 FPS smooth & very light
        }
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }
}
