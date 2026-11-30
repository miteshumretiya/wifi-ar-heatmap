package com.example.wifiar

import android.content.Context
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.SystemClock
import com.google.ar.core.Frame
import com.google.ar.core.Plane
import com.google.ar.core.Pose
import com.google.ar.core.Session
import com.google.ar.core.TrackingFailureReason
import com.google.ar.core.TrackingState
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Runs on the GL thread every frame: draws the camera image, floor heatmap, dots and markers,
 * records new samples as the phone moves, handles taps and (optionally) video recording.
 */
class ArRenderer(
    context: Context,
    private val store: SampleStore,
    private val sources: Sources,
    private val settings: Settings,
    private val density: Float,
    private val listener: Listener,
) : GLSurfaceView.Renderer {

    interface Listener {
        fun onStatus(text: String)
        fun onSampleTapped(sample: Sample, distanceM: Float)
        fun onReferencePointSet(index: Int)
        fun onHint(text: String)
        fun onRecordingStarted()
        fun onRecordingStopped(file: File?, error: String?)
    }

    @Volatile var session: Session? = null
    @Volatile var recording = true
    @Volatile var mode = Mode.WIFI
    @Volatile var analysis: AnalysisResult? = null

    // Published for the UI thread (minimap, finder arrow).
    @Volatile var cameraPos: FloatArray? = null
        private set
    @Volatile var cameraForward: FloatArray? = null
        private set
    @Volatile var finderAngleDeg: Float? = null
        private set
    @Volatile var finderDistanceM: Float = 0f
        private set
    @Volatile var floorY: Float = Float.NaN
        private set
    @Volatile var isTracking = false
        private set

    // Reference points for saving/loading maps. alignStep: -1 = off, 0 = waiting for A, 1 = for B.
    @Volatile var refA: FloatArray? = null
    @Volatile var refB: FloatArray? = null
    @Volatile var alignStep = -1

    /** Set to true to run one speed test at the current spot. */
    @Volatile var speedTestRequested = false

    private val background = BackgroundRenderer()
    private val points = PointRenderer()
    private val heatmap = HeatmapRenderer()
    private val video = VideoRecorder(context)
    @Volatile private var wantVideo = false

    private val viewMatrix = FloatArray(16)
    private val projMatrix = FloatArray(16)
    private val vpMatrix = FloatArray(16)

    @Volatile private var displayRotation = 0
    @Volatile private var geometryChanged = true
    private var viewportWidth = 1
    private var viewportHeight = 1
    private var textureBoundTo: Session? = null

    private val taps = ConcurrentLinkedQueue<FloatArray>()

    private var currentSamples: List<Sample> = emptyList()
    private var samplesKey: Any? = null
    private val lastSamplePos = HashMap<Mode, FloatArray>()
    private var lastSampleTime = 0L
    private var lastStatusTime = 0L
    private var frameCount = 0L
    private var floorFromPlane = false

    val isVideoRecording: Boolean get() = video.isRecording || wantVideo

    fun setDisplayRotation(rotation: Int) {
        displayRotation = rotation
        geometryChanged = true
    }

    fun queueTap(x: Float, y: Float) {
        taps.add(floatArrayOf(x, y))
    }

    fun setVideoRecording(on: Boolean) {
        wantVideo = on
    }

    /** Call on the GL thread (via queueEvent) before pausing. */
    fun stopVideoNow() {
        wantVideo = false
        if (video.isRecording) listener.onRecordingStopped(video.stop(), null)
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        background.createOnGlThread()
        points.createOnGlThread()
        heatmap.createOnGlThread()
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
            return
        }
        frameCount++

        handleVideoState()
        background.draw(frame)

        val camera = frame.camera
        val tracking = camera.trackingState == TrackingState.TRACKING
        isTracking = tracking
        if (!tracking) {
            finderAngleDeg = null
            taps.clear()
            recordVideoFrame(frame, tracking = false)
            postStatus(trackingHint(camera.trackingFailureReason))
            return
        }

        camera.getViewMatrix(viewMatrix, 0)
        camera.getProjectionMatrix(projMatrix, 0, 0.05f, 100f)
        Matrix.multiplyMM(vpMatrix, 0, projMatrix, 0, viewMatrix, 0)

        val pose = camera.pose
        cameraPos = floatArrayOf(pose.tx(), pose.ty(), pose.tz())
        val z = pose.zAxis
        cameraForward = floatArrayOf(-z[0], -z[1], -z[2])

        if (frameCount % 15L == 0L || floorY.isNaN()) updateFloor(s, pose.ty())
        refreshSamples()
        maybeRecordSample(pose)
        updateFinder(pose)
        processTaps(frame)

        drawOverlay(viewportHeight)
        recordVideoFrame(frame, tracking = true)
        postStatus(null)
    }

    // ---------------------------------------------------------------- drawing

    private fun drawOverlay(vpHeight: Int) {
        val m = mode
        val scale = m.scale(settings)
        val a = analysis?.takeIf { it.mode == m }
        if (settings.showHeatmap) {
            heatmap.draw(a?.grid, scale, floorY, settings.heatOpacity, viewMatrix, projMatrix)
        }
        if (settings.showDots) {
            points.drawSamples(
                currentSamples, Triple(samplesKey, settings.version, scale), scale,
                settings.dotSizeCm / 100f, viewMatrix, projMatrix, vpHeight,
            )
        }
        points.drawMarkers(buildMarkers(a), viewMatrix, projMatrix, vpHeight)
    }

    private fun buildMarkers(a: AnalysisResult?): List<Marker> {
        val list = ArrayList<Marker>(4)
        val pulse = 1f + 0.15f * sin(SystemClock.uptimeMillis() / 250.0).toFloat()
        val src = a?.source
        if (src != null && settings.showFinder) {
            list.add(Marker(src[0], src[1], src[2], 1f, 1f, 1f, 0.28f * pulse))
        }
        val ext = a?.extender
        if (ext != null && settings.showExtender) {
            list.add(Marker(ext[0], ext[1], ext[2], 0.1f, 0.6f, 1f, 0.24f))
        }
        val fy = if (floorY.isNaN()) 0f else floorY
        refA?.let { list.add(Marker(it[0], fy + 0.02f, it[2], 1f, 1f, 1f, 0.12f)) }
        refB?.let { list.add(Marker(it[0], fy + 0.02f, it[2], 1f, 0.2f, 0.9f, 0.12f)) }
        return list
    }

    // ---------------------------------------------------------------- video

    private fun handleVideoState() {
        if (wantVideo && !video.isRecording) {
            val error = video.start(viewportWidth, viewportHeight)
            if (error != null) {
                wantVideo = false
                listener.onRecordingStopped(null, error)
            } else {
                listener.onRecordingStarted()
            }
        } else if (!wantVideo && video.isRecording) {
            listener.onRecordingStopped(video.stop(), null)
        }
    }

    private fun recordVideoFrame(frame: Frame, tracking: Boolean) {
        if (!video.isRecording) return
        video.drawFrame(frame.timestamp) { _, h ->
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
            background.draw(frame)
            if (tracking) drawOverlay(h)
        }
        GLES20.glViewport(0, 0, viewportWidth, viewportHeight)
    }

    // ---------------------------------------------------------------- sampling

    private fun refreshSamples() {
        val key = store.version to mode
        if (key != samplesKey) {
            currentSamples = store.copy(mode)
            samplesKey = key
            if (currentSamples.isEmpty()) lastSamplePos.remove(mode)
        }
    }

    /** Where a new dot goes: a little in front of the lens so you see it appear. */
    private fun dotPosition(cameraPose: Pose): FloatArray =
        cameraPose.transformPoint(floatArrayOf(0f, 0f, -DOT_DISTANCE_M))

    private fun maybeRecordSample(cameraPose: Pose) {
        val m = mode
        if (m == Mode.SPEED) {
            maybeRunSpeedTest(cameraPose)
            return
        }
        if (!recording) return
        val now = SystemClock.uptimeMillis()
        if (now - lastSampleTime < SAMPLE_INTERVAL_MS) return
        val reading = sources.live(m) ?: return
        val p = dotPosition(cameraPose)
        val last = lastSamplePos[m]
        if (last != null && distance(last, p) < settings.spacingCm / 100f) return

        store.add(Sample(p[0], p[1], p[2], m, reading.value, System.currentTimeMillis(), reading.label, reading.detail))
        lastSamplePos[m] = p
        lastSampleTime = now
    }

    private fun maybeRunSpeedTest(cameraPose: Pose) {
        val manual = speedTestRequested
        if (!manual && (!recording || !settings.autoSpeedTest)) return
        if (sources.speed.busy || sources.wifi.latestRssi == null) return
        val p = dotPosition(cameraPose)
        val last = lastSamplePos[Mode.SPEED]
        if (!manual && last != null && distance(last, p) < SPEED_SPACING_M) return
        speedTestRequested = false
        lastSamplePos[Mode.SPEED] = p
        val label = sources.wifi.ssid ?: "WiFi"
        val rssi = sources.wifi.latestRssi
        sources.speed.start { result ->
            if (result != null) {
                val mb = result.bytes / 1_000_000f
                val detail = String.format(
                    Locale.US, "ping %s • %.1f MB tested • signal %s dBm",
                    result.pingMs?.let { "$it ms" } ?: "?", mb, rssi?.toString() ?: "?",
                )
                store.add(Sample(p[0], p[1], p[2], Mode.SPEED, result.mbps, System.currentTimeMillis(), label, detail))
            }
        }
    }

    // ---------------------------------------------------------------- floor & finder

    private fun updateFloor(s: Session, cameraY: Float) {
        var lowest = Float.MAX_VALUE
        for (plane in s.getAllTrackables(Plane::class.java)) {
            if (plane.trackingState != TrackingState.TRACKING) continue
            if (plane.subsumedBy != null) continue
            if (plane.type != Plane.Type.HORIZONTAL_UPWARD_FACING) continue
            val y = plane.centerPose.ty()
            if (y < cameraY - 0.4f && y < lowest) lowest = y
        }
        if (lowest != Float.MAX_VALUE) {
            floorY = lowest
            floorFromPlane = true
        } else if (floorY.isNaN() || !floorFromPlane) {
            // No floor detected yet: assume the phone is held about 1.4 m above it.
            if (floorY.isNaN()) floorY = cameraY - 1.4f
        }
    }

    private fun updateFinder(pose: Pose) {
        val a = analysis
        val src = a?.source
        if (!settings.showFinder || a == null || a.mode != mode || !mode.supportsFinder || src == null) {
            finderAngleDeg = null
            return
        }
        val v = FloatArray(4)
        Matrix.multiplyMV(v, 0, viewMatrix, 0, floatArrayOf(src[0], src[1], src[2], 1f), 0)
        finderAngleDeg = Math.toDegrees(atan2(v[0].toDouble(), (-v[2]).toDouble())).toFloat()
        finderDistanceM = hypot(src[0] - pose.tx(), src[2] - pose.tz())
    }

    // ---------------------------------------------------------------- taps

    private fun processTaps(frame: Frame) {
        while (true) {
            val t = taps.poll() ?: break
            if (alignStep >= 0) {
                val p = hitFloor(frame, t[0], t[1])
                if (p == null) {
                    listener.onHint("Couldn't find the floor there. Point at the floor and tap again.")
                    continue
                }
                if (alignStep == 0) {
                    refA = p
                    refB = null
                    alignStep = 1
                    listener.onReferencePointSet(0)
                } else {
                    val a = refA ?: continue
                    if (hypot(a[0] - p[0], a[2] - p[2]) < 0.5f) {
                        listener.onHint("Point B must be at least 50 cm from point A.")
                        continue
                    }
                    refB = p
                    alignStep = -1
                    listener.onReferencePointSet(1)
                }
            } else {
                pickSample(t[0], t[1])
            }
        }
    }

    private fun pickSample(sx: Float, sy: Float) {
        val maxDist = 40f * density
        var best: Sample? = null
        var bestD = maxDist
        val v = FloatArray(4)
        val p = FloatArray(4)
        p[3] = 1f
        for (s in currentSamples) {
            p[0] = s.x; p[1] = s.y; p[2] = s.z
            Matrix.multiplyMV(v, 0, vpMatrix, 0, p, 0)
            if (v[3] <= 0f) continue
            val px = (v[0] / v[3] + 1f) / 2f * viewportWidth
            val py = (1f - v[1] / v[3]) / 2f * viewportHeight
            val d = hypot(px - sx, py - sy)
            if (d < bestD) {
                bestD = d
                best = s
            }
        }
        val b = best ?: return
        val c = cameraPos ?: return
        val dist = sqrt((b.x - c[0]) * (b.x - c[0]) + (b.y - c[1]) * (b.y - c[1]) + (b.z - c[2]) * (b.z - c[2]))
        listener.onSampleTapped(b, dist)
    }

    /** Floor point under a screen tap: ARCore plane hit first, else intersect with the floor height. */
    private fun hitFloor(frame: Frame, sx: Float, sy: Float): FloatArray? {
        for (hit in frame.hitTest(sx, sy)) {
            val t = hit.trackable
            if (t is Plane && t.type == Plane.Type.HORIZONTAL_UPWARD_FACING && t.isPoseInPolygon(hit.hitPose)) {
                val hp = hit.hitPose
                return floatArrayOf(hp.tx(), hp.ty(), hp.tz())
            }
        }
        val fy = floorY
        if (fy.isNaN()) return null
        val inv = FloatArray(16)
        if (!Matrix.invertM(inv, 0, vpMatrix, 0)) return null
        val nx = 2f * sx / viewportWidth - 1f
        val ny = 1f - 2f * sy / viewportHeight
        val near = FloatArray(4)
        val far = FloatArray(4)
        Matrix.multiplyMV(near, 0, inv, 0, floatArrayOf(nx, ny, -1f, 1f), 0)
        Matrix.multiplyMV(far, 0, inv, 0, floatArrayOf(nx, ny, 1f, 1f), 0)
        for (i in 0..2) {
            near[i] /= near[3]
            far[i] /= far[3]
        }
        val dx = far[0] - near[0]
        val dy = far[1] - near[1]
        val dz = far[2] - near[2]
        if (dy > -1e-4f) return null  // looking up, never hits the floor
        val t = (fy - near[1]) / dy
        if (t < 0f) return null
        return floatArrayOf(near[0] + t * dx, fy, near[2] + t * dz)
    }

    // ---------------------------------------------------------------- status

    private fun postStatus(hint: String?) {
        val now = SystemClock.uptimeMillis()
        if (now - lastStatusTime < STATUS_INTERVAL_MS) return
        lastStatusTime = now

        val m = mode
        val reading = sources.live(m)
        val text = buildString {
            append(m.title)
            if (reading != null) append(": ").append(reading.label)
            if (m == Mode.BLUETOOTH && reading == null) sources.bluetooth.targetName()?.let { append(": ").append(it) }
            append('\n')
            if (reading != null) {
                append("Now: ").append(m.format(reading.value)).append(" (").append(m.quality(reading.value)).append(')')
                if (reading.detail.isNotBlank() && m != Mode.BLUETOOTH) append(" • ").append(reading.detail)
            } else {
                append(sources.problem(m))
            }
            if (m == Mode.SPEED && sources.speed.busy && reading != null) append("\nTesting speed…")
            append('\n').append("Points: ").append(currentSamples.size)
            append(if (recording) "  •  recording" else "  •  paused")
            if (video.isRecording) append("  •  ● REC")
            val a = analysis?.takeIf { it.mode == m }
            val angle = finderAngleDeg
            if (angle != null && a != null) {
                append('\n').append(m.sourceName).append(String.format(Locale.US, " ≈ %.1f m away", finderDistanceM))
                append(String.format(Locale.US, " (fit %.0f%%)", a.sourceConfidence * 100))
            }
            when (alignStep) {
                0 -> append("\n➊ Tap the floor at reference point A (e.g. a door corner)")
                1 -> append("\n➋ Now tap reference point B (another fixed spot, 1 m+ away)")
            }
            if (hint != null) append('\n').append(hint)
        }
        listener.onStatus(text)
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
        const val SAMPLE_INTERVAL_MS = 150L
        const val DOT_DISTANCE_M = 0.30f
        const val SPEED_SPACING_M = 0.75f
        const val STATUS_INTERVAL_MS = 250L
    }
}
