package com.example.wifiar

import android.opengl.GLES20
import java.nio.FloatBuffer

/** A special marker drawn as a ringed dot (router estimate, extender spot, reference points). */
class Marker(
    val x: Float, val y: Float, val z: Float,
    val r: Float, val g: Float, val b: Float,
    val sizeM: Float,
)

/**
 * Draws samples as round coloured dots fixed in 3D space (they shrink with distance),
 * and markers as dots with a white ring.
 */
class PointRenderer {

    private var program = 0
    private var aPosition = 0
    private var aColor = 0
    private var aSize = 0
    private var uView = 0
    private var uProj = 0
    private var uPointScale = 0
    private var uRing = 0

    private var buffer: FloatBuffer = ShaderUtil.allocFloats(FLOATS_PER_POINT * 1024)
    private var pointCount = 0
    private var builtKey: Any? = null
    private var markerBuffer: FloatBuffer = ShaderUtil.allocFloats(FLOATS_PER_POINT * 8)
    private val rgb = FloatArray(3)

    fun createOnGlThread() {
        program = ShaderUtil.createProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        aPosition = GLES20.glGetAttribLocation(program, "a_Position")
        aColor = GLES20.glGetAttribLocation(program, "a_Color")
        aSize = GLES20.glGetAttribLocation(program, "a_Size")
        uView = GLES20.glGetUniformLocation(program, "u_View")
        uProj = GLES20.glGetUniformLocation(program, "u_Proj")
        uPointScale = GLES20.glGetUniformLocation(program, "u_PointScale")
        uRing = GLES20.glGetUniformLocation(program, "u_Ring")
        builtKey = null
    }

    /** [key] changes whenever [samples], the scale or the dot size change. */
    fun drawSamples(
        samples: List<Sample>, key: Any, scale: ValueScale, dotSizeM: Float,
        view: FloatArray, proj: FloatArray, viewportHeight: Int,
    ) {
        if (key != builtKey) {
            val needed = samples.size * FLOATS_PER_POINT
            if (buffer.capacity() < needed) buffer = ShaderUtil.allocFloats(maxOf(needed, buffer.capacity() * 2))
            buffer.clear()
            for (s in samples) {
                scale.writeRgb(s.value, rgb)
                buffer.put(s.x).put(s.y).put(s.z).put(rgb[0]).put(rgb[1]).put(rgb[2]).put(dotSizeM)
            }
            pointCount = samples.size
            builtKey = key
        }
        draw(buffer, pointCount, ring = false, view, proj, viewportHeight)
    }

    fun drawMarkers(markers: List<Marker>, view: FloatArray, proj: FloatArray, viewportHeight: Int) {
        if (markers.isEmpty()) return
        val needed = markers.size * FLOATS_PER_POINT
        if (markerBuffer.capacity() < needed) markerBuffer = ShaderUtil.allocFloats(needed)
        markerBuffer.clear()
        for (m in markers) markerBuffer.put(m.x).put(m.y).put(m.z).put(m.r).put(m.g).put(m.b).put(m.sizeM)
        draw(markerBuffer, markers.size, ring = true, view, proj, viewportHeight)
    }

    private fun draw(
        buf: FloatBuffer, count: Int, ring: Boolean,
        view: FloatArray, proj: FloatArray, viewportHeight: Int,
    ) {
        if (count == 0) return
        GLES20.glUseProgram(program)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(true)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)

        GLES20.glUniformMatrix4fv(uView, 1, false, view, 0)
        GLES20.glUniformMatrix4fv(uProj, 1, false, proj, 0)
        // Pixels per metre at 1 m distance; the shader multiplies by size and divides by distance.
        GLES20.glUniform1f(uPointScale, proj[5] * viewportHeight / 2f)
        GLES20.glUniform1f(uRing, if (ring) 1f else 0f)

        val stride = FLOATS_PER_POINT * 4
        buf.position(0)
        GLES20.glVertexAttribPointer(aPosition, 3, GLES20.GL_FLOAT, false, stride, buf)
        buf.position(3)
        GLES20.glVertexAttribPointer(aColor, 3, GLES20.GL_FLOAT, false, stride, buf)
        buf.position(6)
        GLES20.glVertexAttribPointer(aSize, 1, GLES20.GL_FLOAT, false, stride, buf)
        GLES20.glEnableVertexAttribArray(aPosition)
        GLES20.glEnableVertexAttribArray(aColor)
        GLES20.glEnableVertexAttribArray(aSize)

        GLES20.glDrawArrays(GLES20.GL_POINTS, 0, count)

        GLES20.glDisableVertexAttribArray(aPosition)
        GLES20.glDisableVertexAttribArray(aColor)
        GLES20.glDisableVertexAttribArray(aSize)
        GLES20.glDisable(GLES20.GL_BLEND)
        buf.position(0)
    }

    private companion object {
        const val FLOATS_PER_POINT = 7   // x, y, z, r, g, b, size

        const val VERTEX_SHADER = """
            uniform mat4 u_View;
            uniform mat4 u_Proj;
            uniform float u_PointScale;
            attribute vec3 a_Position;
            attribute vec3 a_Color;
            attribute float a_Size;
            varying vec3 v_Color;
            void main() {
                vec4 eye = u_View * vec4(a_Position, 1.0);
                gl_Position = u_Proj * eye;
                gl_PointSize = clamp(a_Size * u_PointScale / max(-eye.z, 0.05), 2.0, 160.0);
                v_Color = a_Color;
            }
        """

        const val FRAGMENT_SHADER = """
            precision mediump float;
            uniform float u_Ring;
            varying vec3 v_Color;
            void main() {
                float d = length(gl_PointCoord - vec2(0.5));
                if (d > 0.5) discard;
                float alpha = 1.0 - smoothstep(0.4, 0.5, d);
                vec3 color = v_Color;
                if (u_Ring > 0.5) {
                    float ring = smoothstep(0.30, 0.34, d);
                    color = mix(v_Color, vec3(1.0), ring);
                    alpha = max(alpha, 0.0);
                }
                gl_FragColor = vec4(color, 0.92 * alpha);
            }
        """
    }
}
