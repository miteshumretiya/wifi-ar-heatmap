package com.example.wifiar

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Draws a top-down floor plan: heat tiles, dots, problem areas (red outline), the estimated
 * router (R) or device (B), the extender spot (★), reference points and you (arrow).
 * Map "up" is the direction the phone faced when the app started.
 */
object MapDrawer {

    class Data(
        val mode: Mode,
        val samples: List<Sample>,
        val scale: ValueScale,
        val analysis: AnalysisResult?,
        val cameraPos: FloatArray?,
        val cameraForward: FloatArray?,
        val refA: FloatArray?,
        val refB: FloatArray?,
        val showExtender: Boolean = true,
        val showSource: Boolean = true,
    )

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val path = Path()

    // Synchronized: the minimap (UI thread) and the PDF report (background) share these paints.
    @Synchronized
    fun draw(canvas: Canvas, rect: RectF, d: Data, density: Float, background: Boolean = true) {
        val dp = density
        if (background) {
            fill.color = Color.argb(215, 16, 20, 24)
            canvas.drawRoundRect(rect, 12 * dp, 12 * dp, fill)
        }
        val a = d.analysis?.takeIf { it.mode == d.mode }
        val grid = a?.grid

        // Bounds of everything worth showing.
        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
        var minZ = Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
        fun include(x: Float, z: Float) {
            if (x < minX) minX = x; if (x > maxX) maxX = x
            if (z < minZ) minZ = z; if (z > maxZ) maxZ = z
        }
        for (s in d.samples) include(s.x, s.z)
        d.cameraPos?.let { include(it[0], it[2]) }
        if (d.showSource) a?.source?.let { include(it[0], it[2]) }
        if (d.showExtender) a?.extender?.let { include(it[0], it[2]) }
        d.refA?.let { include(it[0], it[2]) }
        d.refB?.let { include(it[0], it[2]) }

        if (minX == Float.MAX_VALUE) {
            text.textSize = 12 * dp
            canvas.drawText("Walk around to build the map", rect.centerX(), rect.centerY(), text)
            return
        }
        // At least 3 m across, plus margin.
        val cx = (minX + maxX) / 2f
        val cz = (minZ + maxZ) / 2f
        val span = max(3f, max(maxX - minX, maxZ - minZ)) + 1f
        val pad = 8 * dp
        val k = min(rect.width() - 2 * pad, rect.height() - 2 * pad) / span
        fun sx(x: Float) = rect.centerX() + (x - cx) * k
        fun sy(z: Float) = rect.centerY() + (z - cz) * k

        canvas.save()
        canvas.clipRect(rect)

        // 1 m grid.
        stroke.color = Color.argb(40, 255, 255, 255)
        stroke.strokeWidth = 1f
        var gx = kotlin.math.floor(cx - span / 2)
        while (gx <= cx + span / 2) { canvas.drawLine(sx(gx), rect.top, sx(gx), rect.bottom, stroke); gx += 1f }
        var gz = kotlin.math.floor(cz - span / 2)
        while (gz <= cz + span / 2) { canvas.drawLine(rect.left, sy(gz), rect.right, sy(gz), stroke); gz += 1f }

        // Heat tiles + problem outlines.
        if (grid != null) {
            val h = grid.cellSize / 2f
            for (i in 0 until grid.size) {
                fill.color = d.scale.colorInt(grid.values[i])
                fill.alpha = 170
                canvas.drawRect(sx(grid.xs[i] - h), sy(grid.zs[i] - h), sx(grid.xs[i] + h), sy(grid.zs[i] + h), fill)
            }
            stroke.color = Color.argb(230, 255, 40, 40)
            stroke.strokeWidth = 1.5f * dp
            for (i in 0 until grid.size) {
                if (d.mode.isProblem(grid.values[i])) {
                    canvas.drawRect(sx(grid.xs[i] - h), sy(grid.zs[i] - h), sx(grid.xs[i] + h), sy(grid.zs[i] + h), stroke)
                }
            }
        }

        // Dots.
        val r = max(1.5f * dp, min(3 * dp, 0.05f * k))
        for (s in d.samples) {
            fill.color = d.scale.colorInt(s.value)
            canvas.drawCircle(sx(s.x), sy(s.z), r, fill)
        }

        // Reference points.
        text.textSize = 10 * dp
        d.refA?.let { label(canvas, sx(it[0]), sy(it[2]), "A", Color.WHITE, 7 * dp) }
        d.refB?.let { label(canvas, sx(it[0]), sy(it[2]), "B", Color.rgb(255, 60, 230), 7 * dp) }

        // Router / device estimate.
        if (d.showSource) a?.source?.let {
            label(canvas, sx(it[0]), sy(it[2]), if (d.mode == Mode.BLUETOOTH) "B" else "R", Color.rgb(30, 30, 30), 9 * dp, ring = true)
        }

        // Extender star.
        if (d.showExtender) a?.extender?.let { star(canvas, sx(it[0]), sy(it[2]), 9 * dp) }

        // You.
        val cp = d.cameraPos
        val cf = d.cameraForward
        if (cp != null) {
            val px = sx(cp[0])
            val py = sy(cp[2])
            var fx = 0f
            var fz = -1f
            if (cf != null) {
                val len = hypot(cf[0], cf[2])
                if (len > 0.01f) { fx = cf[0] / len; fz = cf[2] / len }
            }
            val size = 9 * dp
            path.reset()
            path.moveTo(px + fx * size, py + fz * size)
            path.lineTo(px - fx * size * 0.6f - fz * size * 0.6f, py - fz * size * 0.6f + fx * size * 0.6f)
            path.lineTo(px - fx * size * 0.6f + fz * size * 0.6f, py - fz * size * 0.6f - fx * size * 0.6f)
            path.close()
            fill.color = Color.WHITE
            fill.alpha = 255
            canvas.drawPath(path, fill)
            stroke.color = Color.BLACK
            stroke.strokeWidth = 1.2f * dp
            canvas.drawPath(path, stroke)
        }

        // Scale bar.
        stroke.color = Color.WHITE
        stroke.strokeWidth = 2 * dp
        val bx = rect.left + 10 * dp
        val by = rect.bottom - 10 * dp
        canvas.drawLine(bx, by, bx + k, by, stroke)
        text.textSize = 9 * dp
        text.textAlign = Paint.Align.LEFT
        canvas.drawText("1 m", bx + k + 4 * dp, by + 3 * dp, text)
        text.textAlign = Paint.Align.CENTER

        canvas.restore()
    }

    private fun label(canvas: Canvas, x: Float, y: Float, s: String, color: Int, radius: Float, ring: Boolean = false) {
        fill.color = if (ring) Color.WHITE else color
        fill.alpha = 255
        canvas.drawCircle(x, y, radius, fill)
        if (ring) {
            stroke.color = Color.BLACK
            stroke.strokeWidth = radius * 0.2f
            canvas.drawCircle(x, y, radius, stroke)
        }
        val old = text.color
        text.color = if (ring || color == Color.WHITE) Color.BLACK else Color.WHITE
        text.textSize = radius * 1.3f
        canvas.drawText(s, x, y + radius * 0.45f, text)
        text.color = old
    }

    private fun star(canvas: Canvas, x: Float, y: Float, r: Float) {
        path.reset()
        for (i in 0 until 10) {
            val rad = if (i % 2 == 0) r else r * 0.45f
            val ang = -Math.PI / 2 + i * Math.PI / 5
            val px = x + (rad * cos(ang)).toFloat()
            val py = y + (rad * sin(ang)).toFloat()
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        path.close()
        fill.color = Color.rgb(30, 150, 255)
        fill.alpha = 255
        canvas.drawPath(path, fill)
        stroke.color = Color.WHITE
        stroke.strokeWidth = r * 0.15f
        canvas.drawPath(path, stroke)
    }
}
