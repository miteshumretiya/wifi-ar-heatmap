package com.example.wifiar

import android.opengl.GLES20
import java.nio.FloatBuffer

/**
 * Draws every sample as a round, coloured dot fixed in 3D space.
 * Dots get smaller with distance, like real objects.
 */
class PointRenderer {

    private var program = 0
    private var aPosition = 0
    private var aColor = 0
    private var uView = 0
    private var uProj = 0
    private var uPointScale = 0

    private var buffer: FloatBuffer = ShaderUtil.allocFloats(FLOATS_PER_POINT * 1024)
    private var pointCount = 0
    private var builtVersion = -1
    private val rgb = FloatArray(3)

    fun createOnGlThread() {
        program = ShaderUtil.createProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        aPosition = GLES20.glGetAttribLocation(program, "a_Position")
        aColor = GLES20.glGetAttribLocation(program, "a_Color")
        uView = GLES20.glGetUniformLocation(program, "u_View")
        uProj = GLES20.glGetUniformLocation(program, "u_Proj")
        uPointScale = GLES20.glGetUniformLocation(program, "u_PointScale")
        builtVersion = -1
    }

    fun draw(store: SampleStore, view: FloatArray, proj: FloatArray, viewportHeight: Int) {
        if (store.version != builtVersion) rebuild(store)
        if (pointCount == 0) return

        GLES20.glUseProgram(program)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(true)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)

        GLES20.glUniformMatrix4fv(uView, 1, false, view, 0)
        GLES20.glUniformMatrix4fv(uProj, 1, false, proj, 0)
        // Pixel size of a dot DOT_SIZE_M wide, 1 metre away. The shader divides by distance.
        GLES20.glUniform1f(uPointScale, DOT_SIZE_M * proj[5] * viewportHeight / 2f)

        val stride = FLOATS_PER_POINT * 4
        buffer.position(0)
        GLES20.glVertexAttribPointer(aPosition, 3, GLES20.GL_FLOAT, false, stride, buffer)
        buffer.position(3)
        GLES20.glVertexAttribPointer(aColor, 3, GLES20.GL_FLOAT, false, stride, buffer)
        GLES20.glEnableVertexAttribArray(aPosition)
        GLES20.glEnableVertexAttribArray(aColor)

        GLES20.glDrawArrays(GLES20.GL_POINTS, 0, pointCount)

        GLES20.glDisableVertexAttribArray(aPosition)
        GLES20.glDisableVertexAttribArray(aColor)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    private fun rebuild(store: SampleStore) {
        val version = store.version
        val samples = store.copy()
        val needed = samples.size * FLOATS_PER_POINT
        if (buffer.capacity() < needed) {
            buffer = ShaderUtil.allocFloats(maxOf(needed, buffer.capacity() * 2))
        }
        buffer.clear()
        for (s in samples) {
            RssiColors.writeRgb(s.rssi, rgb)
            buffer.put(s.x).put(s.y).put(s.z).put(rgb[0]).put(rgb[1]).put(rgb[2])
        }
        buffer.position(0)
        pointCount = samples.size
        builtVersion = version
    }

    private companion object {
        const val FLOATS_PER_POINT = 6   // x, y, z, r, g, b
        const val DOT_SIZE_M = 0.06f     // each dot is ~6 cm across in the real world

        const val VERTEX_SHADER = """
            uniform mat4 u_View;
            uniform mat4 u_Proj;
            uniform float u_PointScale;
            attribute vec3 a_Position;
            attribute vec3 a_Color;
            varying vec3 v_Color;
            void main() {
                vec4 eye = u_View * vec4(a_Position, 1.0);
                gl_Position = u_Proj * eye;
                gl_PointSize = clamp(u_PointScale / max(-eye.z, 0.05), 2.0, 120.0);
                v_Color = a_Color;
            }
        """

        const val FRAGMENT_SHADER = """
            precision mediump float;
            varying vec3 v_Color;
            void main() {
                float d = length(gl_PointCoord - vec2(0.5));
                if (d > 0.5) discard;
                float alpha = 1.0 - smoothstep(0.38, 0.5, d);
                gl_FragColor = vec4(v_Color, 0.9 * alpha);
            }
        """
    }
}
