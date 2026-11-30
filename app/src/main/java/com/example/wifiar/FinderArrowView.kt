package com.example.wifiar

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View

/** Arrow that points toward the estimated router / Bluetooth device. */
class FinderArrowView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val density = resources.displayMetrics.density
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(170, 0, 0, 0) }
    private val arrow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        textSize = 13 * density
        isFakeBoldText = true
    }
    private val path = Path()

    private var angleDeg = 0f
    private var label = ""

    fun update(angle: Float, text: String) {
        angleDeg = angle
        label = text
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val r = minOf(width.toFloat(), height - 22 * density) / 2f
        val cy = r
        canvas.drawCircle(cx, cy, r, bg)
        canvas.save()
        canvas.rotate(angleDeg, cx, cy)
        path.reset()
        path.moveTo(cx, cy - r * 0.75f)
        path.lineTo(cx + r * 0.45f, cy + r * 0.35f)
        path.lineTo(cx, cy + r * 0.12f)
        path.lineTo(cx - r * 0.45f, cy + r * 0.35f)
        path.close()
        canvas.drawPath(path, arrow)
        canvas.restore()
        canvas.drawText(label, cx, height - 4 * density, textPaint)
    }
}
