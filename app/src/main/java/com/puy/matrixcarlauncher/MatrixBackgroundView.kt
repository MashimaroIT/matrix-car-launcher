package com.puy.matrixcarlauncher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * Dual-mode animated HUD background (strictly separated, never mixed):
 * - Matrix themes: trailing Katakana Matrix Rain + subtle grid
 * - Tron themes (TRON_LEGACY / TRON_ARES): 3D Perspective Floor Grid + paired 3D Light Cycle light-walls
 */
class MatrixBackgroundView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val random = Random(SystemClock.uptimeMillis())
    private var theme = CarHudTheme.MATRIX_GREEN
    private var animEnabled = true
    private var speedMultiplier = 1.0f
    private var isRunning = false
    private var lastTickMs = 0L

    private val bgPaint = Paint().apply {
        color = Color.rgb(4, 8, 6)
        style = Paint.Style.FILL
    }

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f
    }

    private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textAlign = Paint.Align.CENTER
    }

    // Matrix Rain state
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

    // Tron 3D Perspective & Light Cycle state (zero per-frame allocations)
    private val wallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val railPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val horizonGlowPaint = Paint().apply { style = Paint.Style.FILL }
    private val wallPath = Path()
    private var horizonShader: LinearGradient? = null
    private var lastHorizonThemeId: String? = null
    private var lastHorizonH = 0f
    private var worldScrollZ = 0f

    private class LightCycle(
        val isAccent: Boolean,
        var ix: Int,
        var iz: Int,
        var dir: Int,
        val speedFactor: Float
    ) {
        var progress = 0f
        val ptCountMax = 14
        val ptsWx = FloatArray(ptCountMax + 1)
        val ptsWz = FloatArray(ptCountMax + 1)
        var ptCount = 0

        fun pushPoint(wx: Float, wz: Float) {
            if (ptCount < ptCountMax) {
                ptsWx[ptCount] = wx
                ptsWz[ptCount] = wz
                ptCount++
            } else {
                for (i in 0 until ptCountMax - 1) {
                    ptsWx[i] = ptsWx[i + 1]
                    ptsWz[i] = ptsWz[i + 1]
                }
                ptsWx[ptCountMax - 1] = wx
                ptsWz[ptCountMax - 1] = wz
            }
        }

        fun clearTrail() {
            ptCount = 0
        }
    }

    // Paired opposing Light Cycles: Legacy = Cyan vs Orange, Ares = Red vs Cyan
    private val cycles = arrayOf(
        LightCycle(isAccent = false, ix = -4, iz = 9, dir = 0, speedFactor = 4.6f),
        LightCycle(isAccent = true, ix = 4, iz = 13, dir = 1, speedFactor = 4.3f),
        LightCycle(isAccent = false, ix = -2, iz = 17, dir = 3, speedFactor = 4.9f),
        LightCycle(isAccent = true, ix = 3, iz = 7, dir = 2, speedFactor = 4.5f)
    )

    private val tickRunnable = Runnable {
        if (isRunning && animEnabled) invalidate()
    }

    fun applySettings(newTheme: CarHudTheme, enabled: Boolean, speed: Float) {
        theme = newTheme
        animEnabled = enabled
        speedMultiplier = speed.coerceIn(0.4f, 2.0f)
        horizonShader = null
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

        horizonShader = null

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

        val now = SystemClock.uptimeMillis()
        val dt = if (lastTickMs == 0L) 0.033f else ((now - lastTickMs) / 1000f).coerceIn(0.001f, 0.05f)
        lastTickMs = now

        if (theme.isTron) {
            drawTronScene(canvas, w, h, dt)
        } else {
            drawMatrixScene(canvas, w, h, dt)
        }

        if (isRunning && animEnabled) {
            val elapsed = SystemClock.uptimeMillis() - now
            val delay = (33L - elapsed).coerceAtLeast(12L) // ~30 FPS gentle on car head unit
            postDelayed(tickRunnable, delay)
        }
    }

    private fun drawTronScene(canvas: Canvas, w: Float, h: Float, dt: Float) {
        val primary = theme.primaryColor
        val accent = theme.accentColor
        bgPaint.color = if (theme == CarHudTheme.TRON_ARES) Color.rgb(11, 3, 6) else Color.rgb(2, 6, 14)
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        val horizonY = h * 0.40f
        val cx = w * 0.5f
        val focal = w * 0.58f
        val pR = Color.red(primary)
        val pG = Color.green(primary)
        val pB = Color.blue(primary)

        if (horizonShader == null || lastHorizonThemeId != theme.id || abs(lastHorizonH - h) > 1f) {
            lastHorizonThemeId = theme.id
            lastHorizonH = h
            horizonShader = LinearGradient(
                0f, horizonY - h * 0.14f,
                0f, horizonY + h * 0.18f,
                intArrayOf(
                    Color.TRANSPARENT,
                    Color.argb(65, pR, pG, pB),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.48f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        horizonGlowPaint.shader = horizonShader
        canvas.drawRect(0f, horizonY - h * 0.14f, w, horizonY + h * 0.18f, horizonGlowPaint)

        // Glowing horizon divider
        gridPaint.strokeWidth = 2.0f
        gridPaint.color = Color.argb(170, pR, pG, pB)
        canvas.drawLine(0f, horizonY, w, horizonY, gridPaint)

        if (animEnabled) {
            worldScrollZ += 2.3f * speedMultiplier * dt
        }

        // 3D Floor Longitudinal Lines
        gridPaint.strokeWidth = 1.2f
        for (ix in -14..14) {
            val wx = ix * TRON_GRID_STEP
            val farScale = focal / TRON_Z_FAR
            val nearScale = focal / TRON_Z_NEAR
            val xFar = cx + wx * farScale
            val yFar = horizonY + TRON_CAM_H * farScale
            val xNear = cx + wx * nearScale
            val yNear = horizonY + TRON_CAM_H * nearScale
            val alpha = if (abs(ix) <= 4) 68 else 36
            gridPaint.color = Color.argb(alpha, pR, pG, pB)
            canvas.drawLine(xFar, yFar, xNear, yNear, gridPaint)
        }

        // 3D Floor Cross Lines scrolling forward
        val firstIz = floorDivIdx(worldScrollZ + TRON_Z_NEAR)
        val lastIz = ceil((worldScrollZ + TRON_Z_FAR) / TRON_GRID_STEP).toInt()
        for (iz in firstIz..lastIz) {
            val wzRel = iz * TRON_GRID_STEP - worldScrollZ
            if (wzRel <= TRON_Z_NEAR || wzRel > TRON_Z_FAR) continue
            val s = focal / wzRel
            val y = horizonY + TRON_CAM_H * s
            val spanX = 14f * TRON_GRID_STEP * s
            val depthFade = (1f - (wzRel - TRON_Z_NEAR) / (TRON_Z_FAR - TRON_Z_NEAR)).coerceIn(0f, 1f)
            gridPaint.color = Color.argb((14 + depthFade * 64).toInt(), pR, pG, pB)
            canvas.drawLine(cx - spanX, y, cx + spanX, y, gridPaint)
        }

        if (!animEnabled) return

        // Step & draw paired 3D Light Cycle ribbons along exact grid tracks
        for (c in cycles) {
            stepCycle(c, dt * speedMultiplier)
            if (c.ptCount < 1) continue

            val cycleColor = if (c.isAccent) accent else primary
            val cR = Color.red(cycleColor)
            val cG = Color.green(cycleColor)
            val cB = Color.blue(cycleColor)

            val headWx = (c.ix + DIR_DX[c.dir] * c.progress) * TRON_GRID_STEP
            val headWz = (c.iz + DIR_DZ[c.dir] * c.progress) * TRON_GRID_STEP
            val totalPts = c.ptCount + 1

            for (i in 0 until totalPts - 1) {
                val wx0 = c.ptsWx[i]
                val wz0 = c.ptsWz[i]
                val wx1 = if (i + 1 < c.ptCount) c.ptsWx[i + 1] else headWx
                val wz1 = if (i + 1 < c.ptCount) c.ptsWz[i + 1] else headWz

                val z0 = wz0 - worldScrollZ
                val z1 = wz1 - worldScrollZ
                if (z0 <= TRON_Z_NEAR * 0.85f || z1 <= TRON_Z_NEAR * 0.85f) continue

                val s0 = focal / z0
                val s1 = focal / z1
                val bx0 = cx + wx0 * s0
                val by0 = horizonY + TRON_CAM_H * s0
                val ty0 = horizonY + (TRON_CAM_H - TRON_WALL_H) * s0
                val bx1 = cx + wx1 * s1
                val by1 = horizonY + TRON_CAM_H * s1
                val ty1 = horizonY + (TRON_CAM_H - TRON_WALL_H) * s1

                val tailFrac = (i + 1).toFloat() / totalPts.toFloat()
                wallPath.reset()
                wallPath.moveTo(bx0, by0)
                wallPath.lineTo(bx1, by1)
                wallPath.lineTo(bx1, ty1)
                wallPath.lineTo(bx0, ty0)
                wallPath.close()

                // 3D translucent vertical Light Wall
                wallPaint.color = Color.argb((28 + tailFrac * 88).toInt().coerceIn(0, 255), cR, cG, cB)
                canvas.drawPath(wallPath, wallPaint)

                // White-hot top rail scaled by perspective
                railPaint.color = Color.argb((90 + tailFrac * 165).toInt().coerceIn(0, 255), 255, 255, 255)
                railPaint.strokeWidth = (s1 * 0.015f).coerceIn(1.0f, 3.4f)
                canvas.drawLine(bx0, ty0, bx1, ty1, railPaint)

                // Colored floor track glow
                railPaint.color = Color.argb((80 + tailFrac * 165).toInt().coerceIn(0, 255), cR, cG, cB)
                railPaint.strokeWidth = (s1 * 0.024f).coerceIn(1.4f, 5.2f)
                canvas.drawLine(bx0, by0, bx1, by1, railPaint)
            }

            // Bright leading Light Cycle orb
            val hz = headWz - worldScrollZ
            if (hz > TRON_Z_NEAR * 0.85f && hz < TRON_Z_FAR) {
                val hs = focal / hz
                val hx = cx + headWx * hs
                val hy = horizonY + (TRON_CAM_H - TRON_WALL_H * 0.5f) * hs
                val rad = (hs * 0.032f).coerceIn(2.2f, 8.5f)
                orbPaint.color = Color.argb(115, cR, cG, cB)
                canvas.drawCircle(hx, hy, rad * 2.2f, orbPaint)
                orbPaint.color = Color.WHITE
                canvas.drawCircle(hx, hy, rad, orbPaint)
            }
        }
    }

    private fun stepCycle(c: LightCycle, dt: Float) {
        c.progress += c.speedFactor * dt
        if (c.progress < 1f) return

        c.ix += DIR_DX[c.dir]
        c.iz += DIR_DZ[c.dir]
        c.progress -= 1f

        val relZ = c.iz * TRON_GRID_STEP - worldScrollZ
        if (relZ < 1.3f || relZ > TRON_Z_FAR - 2f || abs(c.ix) > 10) {
            c.ix = random.nextInt(-5, 6)
            c.iz = floorDivIdx(worldScrollZ) + 5 + random.nextInt(9)
            c.dir = random.nextInt(4)
            c.progress = 0f
            c.clearTrail()
            c.pushPoint(c.ix * TRON_GRID_STEP, c.iz * TRON_GRID_STEP)
            return
        }

        c.pushPoint(c.ix * TRON_GRID_STEP, c.iz * TRON_GRID_STEP)

        // Clean 90-degree perpendicular grid turn (never 180° reverse)
        if (random.nextFloat() < 0.42f) {
            c.dir = if (c.dir <= 1) {
                if (relZ > 12f) 3 else if (random.nextBoolean()) 2 else 3
            } else {
                when {
                    c.ix > 3 -> 1
                    c.ix < -3 -> 0
                    else -> if (random.nextBoolean()) 0 else 1
                }
            }
        }
    }

    private fun floorDivIdx(value: Float): Int = kotlin.math.floor(value / TRON_GRID_STEP).toInt()

    private fun drawMatrixScene(canvas: Canvas, w: Float, h: Float, dt: Float) {
        bgPaint.color = Color.rgb(4, 8, 6)
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        // Subtle sci-fi grid behind Matrix Rain
        gridPaint.strokeWidth = 1f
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

        if (!animEnabled || cols == 0) return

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
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    private fun randomGlyph(): Char = GLYPHS[random.nextInt(GLYPHS.size)]

    companion object {
        private const val TRON_GRID_STEP = 1.6f
        private const val TRON_Z_NEAR = 0.65f
        private const val TRON_Z_FAR = 26.0f
        private const val TRON_CAM_H = 1.85f
        private const val TRON_WALL_H = 0.24f

        private val DIR_DX = intArrayOf(1, -1, 0, 0)
        private val DIR_DZ = intArrayOf(0, 0, 1, -1)

        private val GLYPHS = (
            "ｱｲｳｴｵｶｷｸｹｺｻｼｽｾｿﾀﾁﾂﾃﾄﾅﾆﾇﾈﾉﾊﾋﾌﾍﾎﾏﾐﾑﾒﾓﾔﾕﾖﾗﾘﾙﾚﾛﾜﾝ" +
                "0123456789Z:・.\"=*+-<>"
            ).toCharArray()
    }
}
