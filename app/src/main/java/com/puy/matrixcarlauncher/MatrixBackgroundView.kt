package com.puy.matrixcarlauncher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.SystemClock
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

class MatrixBackgroundView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val random = Random(SystemClock.uptimeMillis())
    private var theme = CarHudTheme.MATRIX_GREEN
    private var rainEnabled = true
    private var speedMultiplier = 1.0f
    private var isRunning = false
    private var lastTickMs = 0L

    private val bgPaint = Paint().apply {
        color = Color.rgb(4, 8, 6)
        style = Paint.Style.FILL
    }

    private val gridPaint = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f
    }

    private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textAlign = Paint.Align.CENTER
    }

    private var cellPx = 28f
    private var colStep = 26f
    private var cols = 0
    private var rows = 0
    private var glyphs = CharArray(0)
    private var headRows = FloatArray(0)
    private var speeds = FloatArray(0)
    private var lengths = IntArray(0)
    private var active = BooleanArray(0)
    private var colColors = IntArray(0)
    private var colTailColors = IntArray(0)
    private val hsvScratch = FloatArray(3)

    private val tickRunnable = Runnable {
        if (isRunning && rainEnabled) invalidate()
    }

    fun applySettings(newTheme: CarHudTheme, enabled: Boolean, speed: Float) {
        theme = newTheme
        rainEnabled = enabled
        speedMultiplier = speed.coerceIn(0.4f, 2.0f)
        invalidate()
    }

    fun start() {
        if (isRunning) return
        isRunning = true
        lastTickMs = SystemClock.uptimeMillis()
        invalidate()
    }

    fun stop() {
        isRunning = false
        removeCallbacks(tickRunnable)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return

        cellPx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            15f,
            resources.displayMetrics
        ).coerceAtLeast(20f)
        colStep = cellPx * 0.96f
        cols = max(8, ceil(w / colStep).toInt() + 1)
        rows = max(8, ceil(h / cellPx).toInt() + 2)

        val total = cols * rows
        glyphs = CharArray(total) { randomGlyph() }
        headRows = FloatArray(cols) { random.nextFloat() * (rows + 24) - 24 }
        speeds = FloatArray(cols) { 5.5f + random.nextFloat() * 8.0f }
        lengths = IntArray(cols) { 14 + random.nextInt(14) }
        active = BooleanArray(cols) { random.nextFloat() < 0.78f }
        colColors = IntArray(cols) { c ->
            hsvScratch[0] = ((c * 14f) % 360f)
            hsvScratch[1] = 0.90f
            hsvScratch[2] = 1.0f
            Color.HSVToColor(hsvScratch)
        }
        colTailColors = IntArray(cols) { c ->
            hsvScratch[0] = ((c * 14f) % 360f)
            hsvScratch[1] = 0.95f
            hsvScratch[2] = 0.35f
            Color.HSVToColor(hsvScratch)
        }
        glyphPaint.textSize = cellPx * 0.90f
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        canvas.drawRect(0f, 0f, w, h, bgPaint)

        // Subtle sci-fi grid behind the rain
        gridPaint.color = Color.argb(
            18,
            Color.red(theme.primaryColor),
            Color.green(theme.primaryColor),
            Color.blue(theme.primaryColor)
        )
        val gridStep = cellPx * 2.5f
        var gx = gridStep
        while (gx < w) {
            canvas.drawLine(gx, 0f, gx, h, gridPaint)
            gx += gridStep
        }
        var gy = gridStep
        while (gy < h) {
            canvas.drawLine(0f, gy, w, gy, gridPaint)
            gy += gridStep
        }

        if (!rainEnabled || cols == 0) return

        val now = SystemClock.uptimeMillis()
        val dt = if (lastTickMs == 0L) 0.033f else ((now - lastTickMs) / 1000f).coerceIn(0.001f, 0.05f)
        lastTickMs = now

        val isRainbow = theme.isRainbow
        val pR = Color.red(theme.primaryColor)
        val pG = Color.green(theme.primaryColor)
        val pB = Color.blue(theme.primaryColor)
        val tR = Color.red(theme.tailColor)
        val tG = Color.green(theme.tailColor)
        val tB = Color.blue(theme.tailColor)

        for (c in 0 until cols) {
            val prevHead = headRows[c].toInt()
            headRows[c] += speeds[c] * speedMultiplier * dt
            val newHead = headRows[c].toInt()

            if (newHead != prevHead && newHead in 0 until rows) {
                glyphs[c * rows + newHead] = randomGlyph()
            }

            val trailLen = lengths[c]
            if (newHead - trailLen > rows) {
                active[c] = random.nextFloat() < 0.78f
                headRows[c] = -(random.nextFloat() * 10f)
                speeds[c] = 5.5f + random.nextFloat() * 8.0f
                lengths[c] = 14 + random.nextInt(14)
            }

            if (!active[c]) continue

            val cPrimary = if (isRainbow) colColors[c] else theme.primaryColor
            val cTail = if (isRainbow) colTailColors[c] else theme.tailColor
            val cpR = if (isRainbow) Color.red(cPrimary) else pR
            val cpG = if (isRainbow) Color.green(cPrimary) else pG
            val cpB = if (isRainbow) Color.blue(cPrimary) else pB
            val ctR = if (isRainbow) Color.red(cTail) else tR
            val ctG = if (isRainbow) Color.green(cTail) else tG
            val ctB = if (isRainbow) Color.blue(cTail) else tB

            val x = c * colStep + cellPx * 0.5f
            val startRow = max(0, newHead - trailLen)
            val endRow = min(rows - 1, newHead)

            for (r in startRow..endRow) {
                val slot = c * rows + r
                if (random.nextFloat() < 0.02f) {
                    glyphs[slot] = randomGlyph()
                }

                val dist = newHead - r
                val y = (r + 1) * cellPx

                if (dist == 0) {
                    glyphPaint.color = theme.headColor
                    glyphPaint.alpha = 200
                } else {
                    val t = (1f - dist.toFloat() / trailLen.toFloat()).coerceIn(0f, 1f)
                    val fade = t * t
                    val rr = (ctR + (cpR - ctR) * t).toInt()
                    val gg = (ctG + (cpG - ctG) * t).toInt()
                    val bb = (ctB + (cpB - ctB) * t).toInt()
                    glyphPaint.color = Color.argb((20 + fade * 135).toInt().coerceIn(0, 255), rr, gg, bb)
                }
                canvas.drawText(glyphs, slot, 1, x, y, glyphPaint)
            }
        }

        if (isRunning) {
            val elapsed = SystemClock.uptimeMillis() - now
            val delay = (33L - elapsed).coerceAtLeast(10L) // ~30 FPS gentle on car head unit
            postDelayed(tickRunnable, delay)
        }
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    private fun randomGlyph(): Char = GLYPHS[random.nextInt(GLYPHS.size)]

    companion object {
        private val GLYPHS = (
            "ｱｲｳｴｵｶｷｸｹｺｻｼｽｾｿﾀﾁﾂﾃﾄﾅﾆﾇﾈﾉﾊﾋﾌﾍﾎﾏﾐﾑﾒﾓﾔﾕﾖﾗﾘﾙﾚﾛﾜﾝ" +
                "0123456789Z:・.\"=*+-<>"
            ).toCharArray()
    }
}
