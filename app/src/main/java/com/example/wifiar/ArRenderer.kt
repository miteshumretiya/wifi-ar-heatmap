package com.example.wifiar

import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.os.SystemClock
import com.google.ar.core.Pose
import com.google.ar.core.Session
import com.google.ar.core.TrackingFailureReason
import com.google.ar.core.TrackingState
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.sqrt

/**
 * Runs on the GL thread every frame:
 * 1. draws the camera image,
 * 2. drops a new coloured dot just in front of the phone when it has moved far enough,
 * 3. draws all dots, anchored in the room by ARCore's motion tracking.
 */
class ArRenderer(
    private val store: SampleStore,
    private val wifi: WifiSampler,
    private val onStatus: (String) -> Unit,
) : GLSurfaceView.Renderer {

    @Volatile var session: Session? = null
    @Volatile var recording = true

    private val background = BackgroundRenderer()
    private val points = PointRenderer()

    private val viewMatrix = FloatArray(16)
    private val projMatrix = FloatArray(16)

    @Volatile private var displayRotation = 0
    @Volatile private var geometryChanged = true
    private var viewportWidth = 1
    private var viewportHeight = 1
    private var textureBoundTo: Session? = null

    private var lastSampleTime = 0L
    private var lastSamplePos: FloatArray? = null
    private var lastStoreVersion = -1
    private var lastStatusTime = 0L

    /** Call from the UI thread when the activity resumes. */
    fun setDisplayRotation(rotation: Int) {
        displayRotation = rotation
        geometryChanged = true
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        background.createOnGlThread()
        points.createOnGlThread()
        textureBoundTo = null
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        viewportWidth = width
        viewportHeight = height
        geometryChanged = true
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        val s = session ?: return

        if (textureBoundTo !== s) {
            s.setCameraTextureName(background.textureId)
            textureBoundTo = s
        }
        if (geometryChanged) {
            geometryChanged = false
            s.setDisplayGeometry(displayRotation, viewportWidth, viewportHeight)
        }

        val frame = try {
            s.update()
        } catch (e: Exception) {
            // Camera busy, session paused mid-frame, etc. Try again next frame.
            return
        }

        background.draw(frame)

        val camera = frame.camera
        if (camera.trackingState != TrackingState.TRACKING) {
            postStatus(trackingHint(camera.trackingFailureReason))
            return
        }

        camera.getViewMatrix(viewMatrix, 0)
        camera.getProjectionMatrix(projMatrix, 0, 0.05f, 100f)

        maybeRecordSample(camera.pose)
        points.draw(store, viewMatrix, projMatrix, viewportHeight)
        postStatus(null)
    }

    private fun maybeRecordSample(cameraPose: Pose) {
        // The user pressed "Clear": forget the last position so we start fresh.
        if (store.version != lastStoreVersion && store.size() == 0) lastSamplePos = null

        if (!recording) return
        val now = SystemClock.uptimeMillis()
        if (now - lastSampleTime < SAMPLE_INTERVAL_MS) return
        val rssi = wifi.latestRssi ?: return

        // The camera looks down its -Z axis: place the dot a little in front of the lens
        // so you see it appear immediately.
        val p = cameraPose.transformPoint(floatArrayOf(0f, 0f, -DOT_DISTANCE_M))

        val last = lastSamplePos
        if (last != null && distance(last, p) < MIN_SPACING_M) return

        store.add(Sample(p[0], p[1], p[2], rssi, System.currentTimeMillis()))
        lastStoreVersion = store.version
        lastSamplePos = p
        lastSampleTime = now
    }

    private fun postStatus(hint: String?) {
        val now = SystemClock.uptimeMillis()
        if (now - lastStatusTime < STATUS_INTERVAL_MS) return
        lastStatusTime = now

        val rssi = wifi.latestRssi
        val text = buildString {
            append("Network: ").append(wifi.ssid ?: "—").append('\n')
            if (rssi == null) {
                append("Signal: not connected to WiFi")
            } else {
                append("Signal: ").append(rssi).append(" dBm (").append(RssiColors.label(rssi)).append(')')
            }
            append('\n').append("Points: ").append(store.size())
            append(if (recording) "  •  recording" else "  •  paused")
            if (hint != null) append('\n').append(hint)
        }
        onStatus(text)
    }

    private fun trackingHint(reason: TrackingFailureReason): String = when (reason) {
        TrackingFailureReason.INSUFFICIENT_LIGHT -> "Too dark: turn on a light"
        TrackingFailureReason.EXCESSIVE_MOTION -> "Moving too fast: slow down"
        TrackingFailureReason.INSUFFICIENT_FEATURES -> "Point the camera at something with detail (not a blank wall)"
        TrackingFailureReason.CAMERA_UNAVAILABLE -> "Camera unavailable"
        else -> "Move the phone slowly to start tracking…"
    }

    private fun distance(a: FloatArray, b: FloatArray): Float {
        val dx = a[0] - b[0]
        val dy = a[1] - b[1]
        val dz = a[2] - b[2]
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    private companion object {
        const val SAMPLE_INTERVAL_MS = 200L
        const val MIN_SPACING_M = 0.10f   // new dot every 10 cm of movement
        const val DOT_DISTANCE_M = 0.30f  // dot appears 30 cm in front of the phone
        const val STATUS_INTERVAL_MS = 250L
    }
}
