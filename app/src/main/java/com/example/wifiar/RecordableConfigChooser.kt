package com.example.wifiar

import android.opengl.GLSurfaceView
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLDisplay

/** Picks an RGBA8888 + depth config that can also render into a video encoder surface. */
class RecordableConfigChooser : GLSurfaceView.EGLConfigChooser {

    override fun chooseConfig(egl: EGL10, display: EGLDisplay): EGLConfig {
        val base = intArrayOf(
            EGL10.EGL_RED_SIZE, 8,
            EGL10.EGL_GREEN_SIZE, 8,
            EGL10.EGL_BLUE_SIZE, 8,
            EGL10.EGL_ALPHA_SIZE, 8,
            EGL10.EGL_DEPTH_SIZE, 16,
            EGL10.EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT,
        )
        return choose(egl, display, base + intArrayOf(EGL_RECORDABLE_ANDROID, 1, EGL10.EGL_NONE))
            ?: choose(egl, display, base + intArrayOf(EGL10.EGL_NONE))
            ?: throw IllegalArgumentException("No suitable EGL config found")
    }

    private fun choose(egl: EGL10, display: EGLDisplay, attribs: IntArray): EGLConfig? {
        val num = IntArray(1)
        if (!egl.eglChooseConfig(display, attribs, null, 0, num) || num[0] <= 0) return null
        val configs = arrayOfNulls<EGLConfig>(num[0])
        if (!egl.eglChooseConfig(display, attribs, configs, num[0], num)) return null
        val value = IntArray(1)
        fun attr(c: EGLConfig, a: Int): Int =
            if (egl.eglGetConfigAttrib(display, c, a, value)) value[0] else 0
        for (c in configs) {
            if (c == null) continue
            if (attr(c, EGL10.EGL_RED_SIZE) == 8 && attr(c, EGL10.EGL_GREEN_SIZE) == 8 &&
                attr(c, EGL10.EGL_BLUE_SIZE) == 8 && attr(c, EGL10.EGL_ALPHA_SIZE) == 8 &&
                attr(c, EGL10.EGL_DEPTH_SIZE) >= 16
            ) return c
        }
        return configs.firstOrNull { it != null }
    }

    private companion object {
        const val EGL_OPENGL_ES2_BIT = 4
        const val EGL_RECORDABLE_ANDROID = 0x3142
    }
}
