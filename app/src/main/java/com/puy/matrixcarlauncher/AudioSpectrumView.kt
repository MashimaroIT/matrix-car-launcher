package com.puy.matrixcarlauncher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

/**
 * Multi-style HUD audio visualizer supporting:
 * - Styles: Classic Bars, Segmented LED, Retro Peak (26-band + Peak Hold + Mirror Reflection), Mirror Wave, Pulse Scope
 * - Color modes: Follow Theme, Hi-Fi (Green-Yellow-Red), Rainbow RGB (animated flow)
 */
class AudioSpectrumView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val barCount = 18
    private val currentHeights = FloatArray(barCount) { 0.10f }
    private val targetHeights = FloatArray(barCount) { 0.10f }
    private val peakLevels = FloatArray(barCount) { 0.12f }
    private val peakHoldUntilMs = LongArray(barCount) { 0L }
    private val random = Random(SystemClock.uptimeMillis())

    private var theme = CarHudTheme.MATRIX_GREEN
    private var style = EqStyle.RETRO_PEAK
    private var colorMode = EqColorMode.FOLLOW_THEME
    private var playing = false
    private var running = false
    private var lastRetargetMs = 0L
    private var phase = 0f
    private var colorFlowDeg = 0f

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val capPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val rect = RectF()
    private val scopePath = Path()
    private val hsvScratch = FloatArray(3)
    private var scopeRainbowShader: LinearGradient? = null
    private var lastScopeW = 0f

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

    fun setEqColorMode(newMode: EqColorMode) {
        colorMode = newMode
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

    private fun effectiveColorMode(): EqColorMode {
        return if (colorMode == EqColorMode.FOLLOW_THEME && theme.isRainbow) {
            EqColorMode.RAINBOW_RGB
        } else {
            colorMode
        }
    }

    private fun resolveColor(barIdx: Int, heightFrac: Float, isPeakCap: Boolean): Int {
        return when (effectiveColorMode()) {
            EqColorMode.RAINBOW_RGB -> {
                val hue = ((barIdx.toFloat() / barCount) * 300f + colorFlowDeg) % 360f
                hsvScratch[0] = hue
                hsvScratch[1] = if (isPeakCap) 0.55f else 0.92f
                hsvScratch[2] = 1.0f
                Color.HSVToColor(hsvScratch)
            }
            EqColorMode.HIFI_CLASSIC -> {
                if (isPeakCap || heightFrac >= 0.78f) {
                    Color.rgb(255, 45, 75)
                } else if (heightFrac >= 0.62f) {
                    Color.rgb(255, 158, 0)
                } else if (heightFrac >= 0.45f) {
                    Color.rgb(255, 220, 0)
                } else {
                    Color.rgb(0, 232, 84)
                }
            }
            EqColorMode.FOLLOW_THEME -> {
                if (isPeakCap) {
                    if (theme.isTron) theme.accentColor else theme.headColor
                } else {
                    theme.primaryColor
                }
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val now = SystemClock.uptimeMillis()
        if (playing && now - lastRetargetMs > 105L) {
            lastRetargetMs = now
            for (i in 0 until barCount) {
                // Multi-peak energy profile across frequency bands
                val waveBias = 0.72f + 0.28f * sin(i * 0.55f + phase * 0.4f)
                targetHeights[i] = (0.16f + random.nextFloat() * 0.82f * waveBias).coerceIn(0.10f, 0.98f)
            }
        }

        var stillAnimating = playing
        for (i in 0 until barCount) {
            val diff = targetHeights[i] - currentHeights[i]
            if (abs(diff) > 0.01f) {
                currentHeights[i] += diff * 0.34f
                stillAnimating = true
            } else {
                currentHeights[i] = targetHeights[i]
            }

            if (currentHeights[i] >= peakLevels[i]) {
                peakLevels[i] = currentHeights[i]
                peakHoldUntilMs[i] = now + 260L
            } else if (now > peakHoldUntilMs[i]) {
                peakLevels[i] = (peakLevels[i] - 0.022f).coerceAtLeast(currentHeights[i])
                if (peakLevels[i] > currentHeights[i] + 0.01f) {
                    stillAnimating = true
                }
            }
        }

        if (playing) {
            phase += 0.28f
            if (effectiveColorMode() == EqColorMode.RAINBOW_RGB) {
                colorFlowDeg = (colorFlowDeg + 2.2f) % 360f
            }
        }

        when (style) {
            EqStyle.CLASSIC_BARS -> drawClassicBars(canvas, w, h)
            EqStyle.SEGMENTED_LED -> drawSegmentedLed(canvas, w, h)
            EqStyle.RETRO_PEAK -> drawRetroPeak(canvas, w, h)
            EqStyle.MIRROR_WAVE -> drawMirrorWave(canvas, w, h)
            EqStyle.PULSE_SCOPE -> drawPulseScope(canvas, w, h)
        }

        if (running && stillAnimating) {
            postDelayed(frameRunnable, 42L)
        }
    }

    private fun drawClassicBars(canvas: Canvas, w: Float, h: Float) {
        val totalSlot = w / barCount
        val barW = (totalSlot * 0.64f).coerceAtLeast(3f)
        val gap = (totalSlot - barW) * 0.5f
        val radius = barW * 0.32f

        for (i in 0 until barCount) {
            val level = currentHeights[i]
            val barH = (h * level).coerceAtLeast(5f)
            val left = i * totalSlot + gap
            val top = h - barH

            val baseColor = resolveColor(i, level, isPeakCap = false)
            val alpha = if (playing) (115 + level * 140).toInt().coerceIn(0, 255) else 55
            barPaint.color = Color.argb(alpha, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor))
            rect.set(left, top, left + barW, h)
            canvas.drawRoundRect(rect, radius, radius, barPaint)

            if (playing) {
                capPaint.color = resolveColor(i, level, isPeakCap = true)
                rect.set(left, top, left + barW, (top + 3.5f).coerceAtMost(h))
                canvas.drawRoundRect(rect, radius, radius, capPaint)
            }
        }
    }

    private fun drawSegmentedLed(canvas: Canvas, w: Float, h: Float) {
        val totalSlot = w / barCount
        val barW = (totalSlot * 0.68f).coerceAtLeast(3f)
        val gapX = (totalSlot - barW) * 0.5f
        val segCount = 11
        val segGapY = (h * 0.025f).coerceAtLeast(1.8f)
        val segH = ((h - segGapY * (segCount - 1)) / segCount).coerceAtLeast(2.5f)

        for (i in 0 until barCount) {
            val litCount = if (playing) {
                (currentHeights[i] * segCount).toInt().coerceIn(1, segCount)
            } else {
                1
            }
            val left = i * totalSlot + gapX
            for (s in 0 until segCount) {
                val frac = (s + 1).toFloat() / segCount
                val segColor = resolveColor(i, frac, isPeakCap = (s >= segCount - 2 && effectiveColorMode() == EqColorMode.FOLLOW_THEME))
                val bottom = h - s * (segH + segGapY)
                val top = bottom - segH
                val alpha = if (s < litCount) {
                    if (playing) (160 + s * 9).coerceIn(0, 255) else 75
                } else {
                    11
                }
                barPaint.color = Color.argb(alpha, Color.red(segColor), Color.green(segColor), Color.blue(segColor))
                rect.set(left, top, left + barW, bottom)
                canvas.drawRoundRect(rect, 2f, 2f, barPaint)
            }
        }
    }

    private fun drawRetroPeak(canvas: Canvas, w: Float, h: Float) {
        val horizonY = h * 0.76f
        val mainH = horizonY - 2f
        val reflH = h - horizonY - 2f

        val totalSlot = w / barCount
        val barW = (totalSlot * 0.70f).coerceAtLeast(3f)
        val gapX = (totalSlot - barW) * 0.5f

        val segCount = 11
        val segGapY = (mainH * 0.028f).coerceAtLeast(1.6f)
        val segH = ((mainH - segGapY * (segCount - 1)) / segCount).coerceAtLeast(2.5f)

        val reflSegs = 4
        val reflSegH = ((reflH - segGapY * (reflSegs - 1)) / reflSegs).coerceAtLeast(2f)

        // Subtle glass horizon reflection line
        val lineCol = resolveColor(barCount / 2, 0.2f, isPeakCap = false)
        linePaint.strokeWidth = 1.2f
        linePaint.color = Color.argb(75, Color.red(lineCol), Color.green(lineCol), Color.blue(lineCol))
        canvas.drawLine(0f, horizonY, w, horizonY, linePaint)

        for (i in 0 until barCount) {
            val litCount = if (playing) {
                (currentHeights[i] * segCount).toInt().coerceIn(1, segCount)
            } else {
                1
            }
            val peakIdx = if (playing) {
                (peakLevels[i] * segCount).toInt().coerceIn(litCount, segCount) - 1
            } else {
                0
            }

            val left = i * totalSlot + gapX

            // Main upward LED stack
            for (s in 0 until segCount) {
                val frac = (s + 1).toFloat() / segCount
                val bottom = horizonY - 2f - s * (segH + segGapY)
                val top = bottom - segH
                if (s < litCount) {
                    val col = resolveColor(i, frac, isPeakCap = false)
                    val a = if (playing) 235 else 85
                    barPaint.color = Color.argb(a, Color.red(col), Color.green(col), Color.blue(col))
                    rect.set(left, top, left + barW, bottom)
                    canvas.drawRoundRect(rect, 1.8f, 1.8f, barPaint)
                } else {
                    val dim = resolveColor(i, frac, isPeakCap = false)
                    barPaint.color = Color.argb(10, Color.red(dim), Color.green(dim), Color.blue(dim))
                    rect.set(left, top, left + barW, bottom)
                    canvas.drawRoundRect(rect, 1.8f, 1.8f, barPaint)
                }
            }

            // Floating Peak Hold cap
            if (playing && peakIdx >= 0) {
                val pBottom = horizonY - 2f - peakIdx * (segH + segGapY)
                val pTop = pBottom - segH
                capPaint.color = resolveColor(i, 1.0f, isPeakCap = true)
                rect.set(left, pTop, left + barW, pBottom)
                canvas.drawRoundRect(rect, 1.8f, 1.8f, capPaint)
            }

            // Mirror Reflection below the horizon line
            val reflLit = litCount.coerceAtMost(reflSegs)
            for (r in 0 until reflLit) {
                val frac = (r + 1).toFloat() / segCount
                val col = resolveColor(i, frac, isPeakCap = false)
                val top = horizonY + 2f + r * (reflSegH + segGapY)
                val bottom = top + reflSegH
                val fadeAlpha = if (playing) (75 - r * 18).coerceAtLeast(14) else (28 - r * 7).coerceAtLeast(8)
                barPaint.color = Color.argb(fadeAlpha, Color.red(col), Color.green(col), Color.blue(col))
                rect.set(left, top, left + barW, bottom)
                canvas.drawRoundRect(rect, 1.5f, 1.5f, barPaint)
            }
        }
    }

    private fun drawMirrorWave(canvas: Canvas, w: Float, h: Float) {
        val totalSlot = w / barCount
        val barW = (totalSlot * 0.60f).coerceAtLeast(3f)
        val gap = (totalSlot - barW) * 0.5f
        val midY = h * 0.5f

        val baseCol = resolveColor(barCount / 2, 0.3f, isPeakCap = false)
        linePaint.strokeWidth = 1.5f
        linePaint.color = Color.argb(70, Color.red(baseCol), Color.green(baseCol), Color.blue(baseCol))
        canvas.drawLine(0f, midY, w, midY, linePaint)

        for (i in 0 until barCount) {
            val level = currentHeights[i]
            val halfH = (midY * 0.92f * level).coerceAtLeast(3f)
            val left = i * totalSlot + gap
            val col = resolveColor(i, level, isPeakCap = false)
            val alpha = if (playing) (125 + level * 130).toInt().coerceIn(0, 255) else 60
            barPaint.color = Color.argb(alpha, Color.red(col), Color.green(col), Color.blue(col))
            rect.set(left, midY - halfH, left + barW, midY + halfH)
            canvas.drawRoundRect(rect, barW * 0.4f, barW * 0.4f, barPaint)
        }
    }

    private fun drawPulseScope(canvas: Canvas, w: Float, h: Float) {
        val midY = h * 0.5f
        val amp = h * 0.42f
        val steps = 64
        val mode = effectiveColorMode()
        val refCol = resolveColor(barCount / 2, 0.5f, isPeakCap = false)

        linePaint.strokeWidth = 1.2f
        linePaint.color = Color.argb(55, Color.red(refCol), Color.green(refCol), Color.blue(refCol))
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

        if (mode == EqColorMode.RAINBOW_RGB || mode == EqColorMode.HIFI_CLASSIC) {
            if (scopeRainbowShader == null || w != lastScopeW) {
                lastScopeW = w
                val colors = if (mode == EqColorMode.RAINBOW_RGB) {
                    intArrayOf(
                        Color.rgb(0, 255, 130),
                        Color.rgb(0, 229, 255),
                        Color.rgb(175, 95, 255),
                        Color.rgb(255, 70, 175),
                        Color.rgb(255, 210, 60)
                    )
                } else {
                    intArrayOf(
                        Color.rgb(0, 232, 84),
                        Color.rgb(255, 220, 0),
                        Color.rgb(255, 45, 75),
                        Color.rgb(255, 220, 0),
                        Color.rgb(0, 232, 84)
                    )
                }
                scopeRainbowShader = LinearGradient(0f, 0f, w, 0f, colors, null, Shader.TileMode.CLAMP)
            }
            linePaint.shader = scopeRainbowShader
            linePaint.strokeWidth = 8f
            linePaint.alpha = if (playing) 80 else 28
            canvas.drawPath(scopePath, linePaint)
            linePaint.strokeWidth = 3f
            linePaint.alpha = 255
            canvas.drawPath(scopePath, linePaint)
            linePaint.shader = null
        } else {
            linePaint.strokeWidth = 8f
            linePaint.color = Color.argb(if (playing) 55 else 20, Color.red(refCol), Color.green(refCol), Color.blue(refCol))
            canvas.drawPath(scopePath, linePaint)
            linePaint.strokeWidth = 3f
            linePaint.color = if (playing) theme.headColor else theme.primaryColor
            canvas.drawPath(scopePath, linePaint)
        }
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }
}
