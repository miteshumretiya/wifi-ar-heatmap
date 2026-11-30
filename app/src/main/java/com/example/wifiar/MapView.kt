package com.example.wifiar

import android.content.Context
import android.graphics.Canvas
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

/** Live top-down floor plan shown in the corner (tap it to enlarge). */
class MapView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null,
) : View(context, attrs) {

    var data: MapDrawer.Data? = null
        set(value) {
            field = value
            invalidate()
        }

    private val rect = RectF()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val d = data ?: return
        rect.set(0f, 0f, width.toFloat(), height.toFloat())
        MapDrawer.draw(canvas, rect, d, resources.displayMetrics.density)
    }
}
