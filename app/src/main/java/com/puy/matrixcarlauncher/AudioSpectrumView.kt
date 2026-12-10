package com.puy.matrixcarlauncher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

/**
 * Multi-style HUD audio visualizer supporting Classic Bars, Segmented LED, Mirror Wave, and Pulse Scope.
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
    private var style = EqStyle.SEGMENTED_LED
    private var playing = false
    private var running = false
    private var lastRetargetMs = 0L
    private var phase = 0f

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val capPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val rect = RectF()
    private val scopePath = Path()

    private val frameRunnable = Runnable {
        if (running) invalidate()
    }

    fun setTheme(newTheme: CarHudTheme) {
        theme = newTheme
        invalidate()
    }

    fun setEqStyle(newStyle: EqStyle) {
        style = newStyle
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
        if (playing && now - lastRetargetMs > 110L) {
            lastRetargetMs = now
            for (i in 0 until barCount) {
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
        if (playing) phase += 0.28f

        when (style) {
            EqStyle.CLASSIC_BARS -> drawClassicBars(canvas, w, h)
            EqStyle.SEGMENTED_LED -> drawSegmentedLed(canvas, w, h)
            EqStyle.MIRROR_WAVE -> drawMirrorWave(canvas, w, h)
            EqStyle.PULSE_SCOPE -> drawPulseScope(canvas, w, h)
        }

        if (running && stillAnimating) {
            postDelayed(frameRunnable, 42L)
        }
    }

    private fun drawClassicBars(canvas: Canvas, w: Float, h: Float) {
        val totalSlot = w / barCount
        val barW = (totalSlot * 0.62f).coerceAtLeast(4f)
        val gap = (totalSlot - barW) * 0.5f
        val radius = barW * 0.32f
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
    }

    private fun drawSegmentedLed(canvas: Canvas, w: Float, h: Float) {
        val totalSlot = w / barCount
        val barW = (totalSlot * 0.66f).coerceAtLeast(4f)
        val gapX = (totalSlot - barW) * 0.5f
        val segCount = 10
        val segGapY = (h * 0.03f).coerceAtLeast(2f)
        val segH = ((h - segGapY * (segCount - 1)) / segCount).coerceAtLeast(3f)

        val pR = Color.red(theme.primaryColor)
        val pG = Color.green(theme.primaryColor)
        val pB = Color.blue(theme.primaryColor)

        for (i in 0 until barCount) {
            val litCount = if (playing) {
                (currentHeights[i] * segCount).toInt().coerceIn(1, segCount)
            } else {
                1
            }
            val left = i * totalSlot + gapX
            for (s in 0 until segCount) {
                val bottom = h - s * (segH + segGapY)
                val top = bottom - segH
                if (s < litCount) {
                    val isPeak = s >= segCount - 2
                    barPaint.color = if (isPeak && playing) {
                        theme.headColor
                    } else {
                        val a = if (playing) (130 + (s * 12)).coerceIn(0, 255) else 70
                        Color.argb(a, pR, pG, pB)
                    }
                } else {
                    barPaint.color = Color.argb(26, pR, pG, pB)
                }
                rect.set(left, top, left + barW, bottom)
                canvas.drawRoundRect(rect, 2.5f, 2.5f, barPaint)
            }
        }
    }

    private fun drawMirrorWave(canvas: Canvas, w: Float, h: Float) {
        val totalSlot = w / barCount
        val barW = (totalSlot * 0.58f).coerceAtLeast(4f)
        val gap = (totalSlot - barW) * 0.5f
        val midY = h * 0.5f
        val pR = Color.red(theme.primaryColor)
        val pG = Color.green(theme.primaryColor)
        val pB = Color.blue(theme.primaryColor)

        linePaint.strokeWidth = 1.5f
        linePaint.color = Color.argb(70, pR, pG, pB)
        canvas.drawLine(0f, midY, w, midY, linePaint)

        for (i in 0 until barCount) {
            val level = currentHeights[i]
            val halfH = (midY * 0.92f * level).coerceAtLeast(3f)
            val left = i * totalSlot + gap
            val alpha = if (playing) (115 + level * 135).toInt().coerceIn(0, 255) else 60
            barPaint.color = Color.argb(alpha, pR, pG, pB)
            rect.set(left, midY - halfH, left + barW, midY + halfH)
            canvas.drawRoundRect(rect, barW * 0.4f, barW * 0.4f, barPaint)
        }
    }

    private fun drawPulseScope(canvas: Canvas, w: Float, h: Float) {
        val midY = h * 0.5f
        val amp = h * 0.40f
        val steps = 56
        val pR = Color.red(theme.primaryColor)
        val pG = Color.green(theme.primaryColor)
        val pB = Color.blue(theme.primaryColor)

        linePaint.strokeWidth = 1.2f
        linePaint.color = Color.argb(55, pR, pG, pB)
        canvas.drawLine(0f, midY, w, midY, linePaint)

        scopePath.reset()
        for (i in 0..steps) {
            val frac = i / steps.toFloat()
            val x = frac * w
            val barIdx = (frac * (barCount - 1)).toInt().coerceIn(0, barCount - 1)
            val env = if (playing) currentHeights[barIdx] else 0.06f
            val wave = sin(frac * 14f + phase) * 0.65f + sin(frac * 27f - phase * 1.4f) * 0.35f
            val y = midY + wave * amp * env
            if (i == 0) scopePath.moveTo(x, y) else scopePath.lineTo(x, y)
        }

        linePaint.strokeWidth = 8f
        linePaint.color = Color.argb(if (playing) 55 else 20, pR, pG, pB)
        canvas.drawPath(scopePath, linePaint)

        linePaint.strokeWidth = 3f
        linePaint.color = if (playing) theme.headColor else theme.primaryColor
        canvas.drawPath(scopePath, linePaint)
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }
}
