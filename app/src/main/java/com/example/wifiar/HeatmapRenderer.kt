package com.example.wifiar

import android.opengl.GLES20
import android.opengl.Matrix
import java.nio.FloatBuffer

/** Paints the interpolated heat grid onto the floor as translucent coloured tiles. */
class HeatmapRenderer {

    private var program = 0
    private var aPosition = 0
    private var aColor = 0
    private var uMvp = 0

    private var buffer: FloatBuffer = ShaderUtil.allocFloats(FLOATS_PER_VERTEX * 6 * 1024)
    private var vertexCount = 0
    private var builtKey: Any? = null
    private val mvp = FloatArray(16)
    private val rgb = FloatArray(3)

    private data class Key(val grid: HeatGrid, val floorCm: Int, val opacity: Int, val scale: ValueScale)

    fun createOnGlThread() {
        program = ShaderUtil.createProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        aPosition = GLES20.glGetAttribLocation(program, "a_Position")
        aColor = GLES20.glGetAttribLocation(program, "a_Color")
        uMvp = GLES20.glGetUniformLocation(program, "u_Mvp")
        builtKey = null
    }

    fun draw(
        grid: HeatGrid?, scale: ValueScale, floorY: Float, opacityPercent: Int,
        view: FloatArray, proj: FloatArray,
    ) {
        if (grid == null || grid.size == 0 || floorY.isNaN()) return
        val key = Key(grid, (floorY * 50).toInt(), opacityPercent, scale)
        if (key != builtKey) rebuild(grid, scale, floorY + 0.01f, opacityPercent / 100f, key)
        if (vertexCount == 0) return

        Matrix.multiplyMM(mvp, 0, proj, 0, view, 0)
        GLES20.glUseProgram(program)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(false)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glUniformMatrix4fv(uMvp, 1, false, mvp, 0)

        val stride = FLOATS_PER_VERTEX * 4
        buffer.position(0)
        GLES20.glVertexAttribPointer(aPosition, 3, GLES20.GL_FLOAT, false, stride, buffer)
        buffer.position(3)
        GLES20.glVertexAttribPointer(aColor, 4, GLES20.GL_FLOAT, false, stride, buffer)
        GLES20.glEnableVertexAttribArray(aPosition)
        GLES20.glEnableVertexAttribArray(aColor)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, vertexCount)

        GLES20.glDisableVertexAttribArray(aPosition)
        GLES20.glDisableVertexAttribArray(aColor)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glDepthMask(true)
        buffer.position(0)
    }

    private fun rebuild(grid: HeatGrid, scale: ValueScale, y: Float, alpha: Float, key: Key) {
        val needed = grid.size * 6 * FLOATS_PER_VERTEX
        if (buffer.capacity() < needed) buffer = ShaderUtil.allocFloats(maxOf(needed, buffer.capacity() * 2))
        buffer.clear()
        val h = grid.cellSize / 2f
        for (i in 0 until grid.size) {
            scale.writeRgb(grid.values[i], rgb)
            val x0 = grid.xs[i] - h
            val x1 = grid.xs[i] + h
            val z0 = grid.zs[i] - h
            val z1 = grid.zs[i] + h
            vertex(x0, y, z0, alpha); vertex(x1, y, z0, alpha); vertex(x1, y, z1, alpha)
            vertex(x0, y, z0, alpha); vertex(x1, y, z1, alpha); vertex(x0, y, z1, alpha)
        }
        vertexCount = grid.size * 6
        buffer.position(0)
        builtKey = key
    }

    private fun vertex(x: Float, y: Float, z: Float, a: Float) {
        buffer.put(x).put(y).put(z).put(rgb[0]).put(rgb[1]).put(rgb[2]).put(a)
    }

    private companion object {
        const val FLOATS_PER_VERTEX = 7   // x, y, z, r, g, b, a

        const val VERTEX_SHADER = """
            uniform mat4 u_Mvp;
            attribute vec3 a_Position;
            attribute vec4 a_Color;
            varying vec4 v_Color;
            void main() {
                gl_Position = u_Mvp * vec4(a_Position, 1.0);
                v_Color = a_Color;
            }
        """

        const val FRAGMENT_SHADER = """
            precision mediump float;
            varying vec4 v_Color;
            void main() {
                gl_FragColor = v_Color;
            }
        """
    }
}
