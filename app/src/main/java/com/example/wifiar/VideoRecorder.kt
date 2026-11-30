package com.example.wifiar

import android.content.Context
import android.media.MediaRecorder
import android.opengl.EGL14
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.os.Build
import android.os.Environment
import java.io.File

/**
 * Records the AR view (camera + dots + heatmap) to an MP4 by drawing each frame a second
 * time into a MediaRecorder surface. All methods must be called on the GL thread.
 */
class VideoRecorder(private val context: Context) {

    private var recorder: MediaRecorder? = null
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var file: File? = null
    private var width = 0
    private var height = 0
    private var frames = 0

    val isRecording: Boolean get() = recorder != null

    /** Returns null on success or an error message. */
    fun start(viewWidth: Int, viewHeight: Int): String? {
        if (recorder != null) return null
        // Keep aspect ratio, longest side 1280, dimensions multiple of 16 for the encoder.
        val scale = minOf(1f, 1280f / maxOf(viewWidth, viewHeight))
        width = ((viewWidth * scale).toInt() / 16 * 16).coerceAtLeast(160)
        height = ((viewHeight * scale).toInt() / 16 * 16).coerceAtLeast(160)

        val dir = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.cacheDir
        val out = File(dir, "wifi_ar_${System.currentTimeMillis()}.mp4")
        val r = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
        try {
            r.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setOutputFile(out.absolutePath)
            r.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            r.setVideoEncodingBitRate(6_000_000)
            r.setVideoFrameRate(30)
            r.setVideoSize(width, height)
            r.prepare()

            val display = EGL14.eglGetCurrentDisplay()
            val ctx = EGL14.eglGetCurrentContext()
            val configId = IntArray(1)
            EGL14.eglQueryContext(display, ctx, EGL14.EGL_CONFIG_ID, configId, 0)
            val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
            val num = IntArray(1)
            EGL14.eglChooseConfig(
                display, intArrayOf(EGL14.EGL_CONFIG_ID, configId[0], EGL14.EGL_NONE), 0,
                configs, 0, 1, num, 0,
            )
            val config = configs[0] ?: throw IllegalStateException("No EGL config")
            eglSurface = EGL14.eglCreateWindowSurface(display, config, r.surface, intArrayOf(EGL14.EGL_NONE), 0)
            if (eglSurface == EGL14.EGL_NO_SURFACE) throw IllegalStateException("Can't record on this phone")

            r.start()
        } catch (e: Exception) {
            releaseSurface()
            try { r.release() } catch (_: Exception) {}
            out.delete()
            return e.message ?: "Couldn't start recording"
        }
        recorder = r
        file = out
        frames = 0
        return null
    }

    /** Draws one video frame by calling [draw] with the video size. */
    fun drawFrame(timestampNs: Long, draw: (width: Int, height: Int) -> Unit) {
        if (recorder == null || eglSurface == EGL14.EGL_NO_SURFACE) return
        val display = EGL14.eglGetCurrentDisplay()
        val ctx = EGL14.eglGetCurrentContext()
        val winDraw = EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW)
        val winRead = EGL14.eglGetCurrentSurface(EGL14.EGL_READ)
        if (!EGL14.eglMakeCurrent(display, eglSurface, eglSurface, ctx)) return
        try {
            GLES20.glViewport(0, 0, width, height)
            draw(width, height)
            EGLExt.eglPresentationTimeANDROID(display, eglSurface, timestampNs)
            EGL14.eglSwapBuffers(display, eglSurface)
            frames++
        } finally {
            EGL14.eglMakeCurrent(display, winDraw, winRead, ctx)
        }
    }

    /** Stops and returns the finished file, or null if nothing usable was recorded. */
    fun stop(): File? {
        val r = recorder ?: return null
        recorder = null
        var ok = frames > 5
        try {
            r.stop()
        } catch (e: RuntimeException) {
            ok = false
        }
        try { r.release() } catch (_: Exception) {}
        releaseSurface()
        val f = file
        file = null
        if (!ok) {
            f?.delete()
            return null
        }
        return f
    }

    private fun releaseSurface() {
        if (eglSurface != EGL14.EGL_NO_SURFACE) {
            EGL14.eglDestroySurface(EGL14.eglGetCurrentDisplay(), eglSurface)
            eglSurface = EGL14.EGL_NO_SURFACE
        }
    }
}
