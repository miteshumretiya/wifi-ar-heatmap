package com.example.wifiar

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.text.InputType
import android.view.GestureDetector
import android.view.Gravity
import android.view.Menu
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Config
import com.google.ar.core.Session
import com.google.ar.core.exceptions.CameraNotAvailableException
import com.google.ar.core.exceptions.UnavailableDeviceNotCompatibleException
import com.google.ar.core.exceptions.UnavailableException
import com.google.ar.core.exceptions.UnavailableUserDeclinedInstallationException
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity(), ArRenderer.Listener {

    private lateinit var surfaceView: GLSurfaceView
    private lateinit var statusText: TextView
    private lateinit var detailCard: TextView
    private lateinit var recordButton: Button
    private lateinit var soundButton: Button
    private lateinit var mapButton: Button
    private lateinit var modeBar: LinearLayout
    private lateinit var legendBar: View
    private lateinit var legendMin: TextView
    private lateinit var legendMax: TextView
    private lateinit var mapView: MapView
    private lateinit var finderArrow: FinderArrowView

    private lateinit var settings: Settings
    private lateinit var sources: Sources
    private lateinit var renderer: ArRenderer
    private lateinit var geiger: GeigerCounter
    private lateinit var mapStorage: MapStorage

    private val store = SampleStore()
    private var session: Session? = null
    private var installRequested = false
    private var cameraPermissionDenied = false
    @Volatile private var mode = Mode.WIFI
    private var mapExpanded = false
    private var pendingLoad: MapStorage.SavedMap? = null
    private var pendingSave = false

    private val ui = Handler(Looper.getMainLooper())
    private val analysisThread = HandlerThread("analysis").apply { start() }
    private val analysisHandler = Handler(analysisThread.looper)
    private var mapSamplesKey: Any? = null
    private var mapSamples: List<Sample> = emptyList()

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            if (results[Manifest.permission.CAMERA] == false) {
                cameraPermissionDenied = true
                statusText.text = "Camera permission is needed for the AR view.\nEnable it in Settings → Apps → WiFi AR Heatmap."
            }
            if (results[Manifest.permission.BLUETOOTH_SCAN] == true) sources.bluetooth.start()
        }

    // ------------------------------------------------------------------ lifecycle

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        surfaceView = findViewById(R.id.surface_view)
        statusText = findViewById(R.id.status_text)
        detailCard = findViewById(R.id.detail_card)
        recordButton = findViewById(R.id.record_button)
        soundButton = findViewById(R.id.sound_button)
        mapButton = findViewById(R.id.map_button)
        modeBar = findViewById(R.id.mode_bar)
        legendBar = findViewById(R.id.legend_bar)
        legendMin = findViewById(R.id.legend_min)
        legendMax = findViewById(R.id.legend_max)
        mapView = findViewById(R.id.map_view)
        finderArrow = findViewById(R.id.finder_arrow)
        applyInsets()

        settings = Settings(this)
        sources = Sources(this)
        mapStorage = MapStorage(this)
        renderer = ArRenderer(this, store, sources, settings, resources.displayMetrics.density, this)
        geiger = GeigerCounter(this) {
            sources.live(mode)?.let { mode.scale(settings).normalize(it.value) }
        }

        surfaceView.preserveEGLContextOnPause = true
        surfaceView.setEGLContextClientVersion(2)
        surfaceView.setEGLConfigChooser(RecordableConfigChooser())
        surfaceView.setRenderer(renderer)
        surfaceView.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        surfaceView.setWillNotDraw(false)

        val taps = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                renderer.queueTap(e.x, e.y)
                return true
            }
            override fun onDown(e: MotionEvent): Boolean = true
        })
        surfaceView.setOnTouchListener { _, event -> taps.onTouchEvent(event) }

        buildModeBar()
        recordButton.setOnClickListener {
            renderer.recording = !renderer.recording
            recordButton.setText(if (renderer.recording) R.string.pause else R.string.record)
        }
        findViewById<Button>(R.id.clear_button).setOnClickListener { confirmClear(mode) }
        soundButton.setOnClickListener { toggleSound() }
        mapButton.setOnClickListener { toggleMap() }
        mapView.setOnClickListener {
            mapExpanded = !mapExpanded
            resizeMap()
        }
        findViewById<Button>(R.id.more_button).setOnClickListener { showMoreMenu(it) }
        detailCard.setOnClickListener { detailCard.visibility = View.GONE }

        setMode(Mode.WIFI)
    }

    override fun onResume() {
        super.onResume()

        if (!hasPermission(Manifest.permission.CAMERA)) {
            if (!cameraPermissionDenied) {
                permissionLauncher.launch(
                    arrayOf(
                        Manifest.permission.CAMERA,
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION,
                    )
                )
            }
            return
        }

        if (session == null && !createSession()) return

        try {
            session?.resume()
        } catch (e: CameraNotAvailableException) {
            statusText.text = "Camera not available. Close other camera apps and reopen this one."
            session = null
            renderer.session = null
            return
        }

        renderer.setDisplayRotation(currentDisplayRotation())
        surfaceView.onResume()
        startSourcesForMode()
        if (soundOn) geiger.start()
        ui.post(uiTick)
        analysisHandler.post(analysisTick)
    }

    override fun onPause() {
        super.onPause()
        ui.removeCallbacks(uiTick)
        analysisHandler.removeCallbacks(analysisTick)
        geiger.stop()
        sources.stopAll()
        if (session != null) {
            if (renderer.isVideoRecording) surfaceView.queueEvent { renderer.stopVideoNow() }
            surfaceView.onPause()
            session?.pause()
        }
    }

    override fun onDestroy() {
        renderer.session = null
        session?.close()
        session = null
        analysisThread.quitSafely()
        super.onDestroy()
    }

    private fun createSession(): Boolean {
        try {
            when (ArCoreApk.getInstance().requestInstall(this, !installRequested)) {
                ArCoreApk.InstallStatus.INSTALL_REQUESTED -> {
                    installRequested = true
                    return false
                }
                else -> Unit
            }
            val newSession = Session(this)
            val config = Config(newSession).apply {
                focusMode = Config.FocusMode.AUTO
                updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
                planeFindingMode = Config.PlaneFindingMode.HORIZONTAL   // finds the floor for the heatmap
                lightEstimationMode = Config.LightEstimationMode.DISABLED
            }
            newSession.configure(config)
            session = newSession
            renderer.session = newSession
            return true
        } catch (e: UnavailableDeviceNotCompatibleException) {
            statusText.text = "Sorry, this phone doesn't support ARCore."
        } catch (e: UnavailableUserDeclinedInstallationException) {
            statusText.text = "Please install \"Google Play Services for AR\" to use this app."
        } catch (e: UnavailableException) {
            statusText.text = "ARCore is not available: ${e.message}"
        } catch (e: Exception) {
            statusText.text = "Could not start AR: ${e.message}"
        }
        return false
    }

    // ------------------------------------------------------------------ periodic work

    /** Refreshes minimap, finder arrow and legend 10× per second. */
    private val uiTick = object : Runnable {
        override fun run() {
            updateFinderArrow()
            if (mapView.visibility == View.VISIBLE) updateMap()
            ui.postDelayed(this, 100)
        }
    }

    /** Re-analyses the current mode's samples (heatmap, router estimate, extender) when they change. */
    private val analysisTick = object : Runnable {
        override fun run() {
            try {
                val m = mode
                val v = store.version
                val prev = renderer.analysis
                if (prev == null || prev.mode != m || prev.sampleVersion != v || prev.settingsVersion != settings.version) {
                    renderer.analysis = Analyzer.analyze(m, store.copy(m), settings, v)
                }
            } catch (_: Exception) {
            }
            analysisHandler.postDelayed(this, 1200)
        }
    }

    private fun updateFinderArrow() {
        val angle = renderer.finderAngleDeg
        if (angle == null) {
            finderArrow.visibility = View.GONE
            return
        }
        finderArrow.visibility = View.VISIBLE
        finderArrow.update(angle, String.format(Locale.US, "%s %.1f m", mode.sourceName, renderer.finderDistanceM))
    }

    private fun updateMap() {
        val key = store.version to mode
        if (key != mapSamplesKey) {
            mapSamples = store.copy(mode)
            mapSamplesKey = key
        }
        mapView.data = MapDrawer.Data(
            mode, mapSamples, mode.scale(settings), renderer.analysis,
            renderer.cameraPos, renderer.cameraForward, renderer.refA, renderer.refB,
            showExtender = settings.showExtender, showSource = settings.showFinder,
        )
    }

    // ------------------------------------------------------------------ modes

    private val modeChips = HashMap<Mode, TextView>()

    private fun buildModeBar() {
        val dp = resources.displayMetrics.density
        for (m in Mode.values()) {
            val chip = TextView(this).apply {
                text = m.shortName
                textSize = 14f
                gravity = Gravity.CENTER
                setPadding((14 * dp).toInt(), (7 * dp).toInt(), (14 * dp).toInt(), (7 * dp).toInt())
                setOnClickListener { setMode(m) }
            }
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.marginEnd = (6 * dp).toInt()
            modeBar.addView(chip, lp)
            modeChips[m] = chip
        }
    }

    private fun setMode(m: Mode) {
        mode = m
        renderer.mode = m
        val dp = resources.displayMetrics.density
        for ((cm, chip) in modeChips) {
            val selected = cm == m
            chip.background = GradientDrawable().apply {
                cornerRadius = 18 * dp
                setColor(if (selected) Color.WHITE else Color.argb(150, 0, 0, 0))
            }
            chip.setTextColor(if (selected) Color.BLACK else Color.WHITE)
        }
        updateLegend()
        if (m == Mode.BLUETOOTH) ensureBluetoothPermission()
        startSourcesForMode()
        detailCard.visibility = View.GONE
        when (m) {
            Mode.SPEED -> hint("Speed mode: a 2-second speed test runs every 75 cm you walk. Uses some data on your WiFi.")
            Mode.MOBILE -> hint("Mobile mode: maps your 4G/5G signal. Great for finding where calls drop.")
            Mode.BLUETOOTH -> hint("Bluetooth mode: tracks the strongest nearby device. Change it under More → Choose Bluetooth device.")
            Mode.MAGNETIC -> hint("Magnetic mode: finds wiring, steel and magnets in walls. Hold the phone close to the wall.")
            Mode.WIFI -> Unit
        }
    }

    private fun startSourcesForMode() {
        if (!hasPermission(Manifest.permission.CAMERA)) return
        sources.startFor(mode)
    }

    private fun updateLegend() {
        val scale = mode.scale(settings)
        legendBar.background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, Colors.gradient(scale.palette)).apply {
            cornerRadius = 6 * resources.displayMetrics.density
        }
        legendMin.text = mode.format(scale.min)
        legendMax.text = mode.format(scale.max)
    }

    private fun ensureBluetoothPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !hasPermission(Manifest.permission.BLUETOOTH_SCAN)) {
            permissionLauncher.launch(arrayOf(Manifest.permission.BLUETOOTH_SCAN))
        }
    }

    // ------------------------------------------------------------------ buttons

    private val soundOn: Boolean get() = soundButton.tag == true

    private fun toggleSound() {
        val on = !soundOn
        soundButton.tag = on
        soundButton.text = if (on) "Sound ✓" else "Sound"
        if (on) {
            geiger.start()
            hint("Geiger mode: faster clicks = stronger ${mode.title.lowercase(Locale.US)}.")
        } else {
            geiger.stop()
        }
    }

    private fun toggleMap() {
        val show = mapView.visibility != View.VISIBLE
        mapView.visibility = if (show) View.VISIBLE else View.GONE
        mapButton.text = if (show) "Map ✓" else "Map"
        if (show) {
            resizeMap()
            updateMap()
        }
    }

    private fun resizeMap() {
        val dp = resources.displayMetrics.density
        val size = if (mapExpanded) (resources.displayMetrics.widthPixels - 24 * dp).toInt() else (160 * dp).toInt()
        mapView.layoutParams = mapView.layoutParams.apply {
            width = size
            height = size
        }
    }

    private fun confirmClear(m: Mode?) {
        val what = m?.title ?: "all modes"
        AlertDialog.Builder(this)
            .setTitle("Clear points?")
            .setMessage("Remove all $what points?")
            .setPositiveButton("Clear") { _, _ -> store.clear(m) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showMoreMenu(anchor: View) {
        val menu = PopupMenu(this, anchor)
        val items = linkedMapOf<Int, Pair<String, () -> Unit>>(
            1 to ("Nearby WiFi & channels" to { showNetworks() }),
            2 to ("Choose Bluetooth device" to { chooseBluetoothDevice() }),
            3 to ("Run speed test here" to { runSpeedTestHere() }),
            4 to ("Set reference points (A, B)" to { startAlign() }),
            5 to ("Save map" to { saveMap() }),
            6 to ("Load saved map" to { loadMap() }),
            7 to ((if (renderer.isVideoRecording) "Stop video recording" else "Record video") to { toggleVideo() }),
            8 to ("PDF report" to { makeReport() }),
            9 to ("Export CSV" to { exportCsv() }),
            10 to ("Clear all modes" to { confirmClear(null) }),
            11 to ("Settings" to { SettingsDialog.show(this, settings) { updateLegend() } }),
        )
        for ((id, item) in items) menu.menu.add(Menu.NONE, id, id, item.first)
        menu.setOnMenuItemClickListener { mi ->
            items[mi.itemId]?.second?.invoke()
            true
        }
        menu.show()
    }

    // ------------------------------------------------------------------ menu actions

    private fun showNetworks() {
        val dp = resources.displayMetrics.density
        val tv = TextView(this).apply {
            typeface = android.graphics.Typeface.MONOSPACE
            textSize = 12f
            setPadding((16 * dp).toInt(), (8 * dp).toInt(), (16 * dp).toInt(), (8 * dp).toInt())
            text = "Scanning…"
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Nearby WiFi & channels")
            .setView(ScrollView(this).apply { addView(tv) })
            .setPositiveButton("Close", null)
            .setOnDismissListener { sources.wifi.stopScanUpdates() }
            .show()
        sources.wifi.requestScan { results ->
            runOnUiThread {
                if (dialog.isShowing) {
                    tv.text = ChannelAnalyzer.report(ChannelAnalyzer.fromScan(results), sources.wifi.bssid)
                }
            }
        }
    }

    private fun chooseBluetoothDevice() {
        if (mode != Mode.BLUETOOTH) setMode(Mode.BLUETOOTH)
        val devices = sources.bluetooth.recentDevices()
        if (devices.isEmpty()) {
            toast("No Bluetooth devices found yet. Wait a few seconds and try again.")
            return
        }
        val labels = devices.map { String.format(Locale.US, "%s  (%.0f dBm)", it.name, it.rssi) }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Map which device?")
            .setItems(labels) { _, which ->
                val d = devices[which]
                if (sources.bluetooth.targetAddress != d.address && store.count(Mode.BLUETOOTH) > 0) {
                    toast("Switched device: clear old Bluetooth points if you don't need them.")
                }
                sources.bluetooth.targetAddress = d.address
            }
            .show()
    }

    private fun runSpeedTestHere() {
        if (mode != Mode.SPEED) setMode(Mode.SPEED)
        if (sources.wifi.latestRssi == null) {
            toast("Connect to WiFi first")
            return
        }
        renderer.speedTestRequested = true
        toast("Testing speed here…")
    }

    private fun startAlign() {
        renderer.alignStep = 0
        hint("Tap the floor at a spot you can find again (e.g. a door corner). That's point A.")
    }

    private fun saveMap() {
        if (store.copyAll().isEmpty()) {
            toast("Nothing to save yet")
            return
        }
        if (renderer.refA == null || renderer.refB == null) {
            pendingSave = true
            AlertDialog.Builder(this)
                .setTitle("Set reference points first")
                .setMessage(
                    "To reload this map later in the same place, tap two fixed spots on the floor " +
                        "(e.g. two door corners). Next time, tap the same two spots and the map lines up."
                )
                .setPositiveButton("Set points") { _, _ -> startAlign() }
                .setNegativeButton("Cancel") { _, _ -> pendingSave = false }
                .show()
            return
        }
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT
            setText("Map ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date())}")
            selectAll()
        }
        AlertDialog.Builder(this)
            .setTitle("Save map")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val a = renderer.refA
                val b = renderer.refB
                if (a != null && b != null) {
                    mapStorage.save(input.text.toString().ifBlank { "Map" }, store.copyAll(), a, b)
                    toast("Map saved")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun loadMap() {
        val maps = mapStorage.list()
        if (maps.isEmpty()) {
            toast("No saved maps yet. Use More → Save map first.")
            return
        }
        val fmt = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
        val labels = maps.map { "${it.name}\n${it.count} points • ${fmt.format(Date(it.createdMs))}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Load saved map")
            .setItems(labels) { _, which ->
                pendingLoad = maps[which]
                AlertDialog.Builder(this)
                    .setTitle("Line up the map")
                    .setMessage("Tap the same two reference spots (A, then B) you used when you saved this map.")
                    .setPositiveButton("OK") { _, _ -> startAlign() }
                    .setNegativeButton("Cancel") { _, _ -> pendingLoad = null }
                    .show()
            }
            .setNeutralButton("Delete all") { _, _ ->
                maps.forEach { mapStorage.delete(it) }
                toast("Saved maps deleted")
            }
            .show()
    }

    private fun toggleVideo() {
        if (renderer.isVideoRecording) {
            renderer.setVideoRecording(false)
        } else {
            renderer.setVideoRecording(true)
        }
    }

    private fun makeReport() {
        toast("Creating report…")
        analysisHandler.post {
            try {
                val file = ReportGenerator.create(this, store, settings, sources, renderer.refA, renderer.refB)
                runOnUiThread { FileExports.share(this, file, "application/pdf", "Share report") }
            } catch (e: Exception) {
                runOnUiThread { toast("Report failed: ${e.message}") }
            }
        }
    }

    private fun exportCsv() {
        val all = store.copyAll()
        if (all.isEmpty()) {
            toast("No points recorded yet")
            return
        }
        FileExports.share(this, FileExports.writeCsv(this, all), "text/csv", "Export measurements")
    }

    // ------------------------------------------------------------------ renderer callbacks (GL thread)

    override fun onStatus(text: String) {
        runOnUiThread { statusText.text = text }
    }

    override fun onSampleTapped(sample: Sample, distanceM: Float) {
        val m = sample.mode
        val time = DateFormat.getTimeInstance(DateFormat.MEDIUM).format(Date(sample.timeMs))
        val text = buildString {
            append(m.title).append(": ").append(m.format(sample.value)).append(" (").append(m.quality(sample.value)).append(")\n")
            append(sample.label)
            if (sample.detail.isNotBlank()) append(" • ").append(sample.detail)
            append('\n').append("Recorded ").append(time)
            append(String.format(Locale.US, " • %.1f m from you", distanceM))
        }
        runOnUiThread {
            detailCard.text = text
            detailCard.visibility = View.VISIBLE
            ui.removeCallbacks(hideDetail)
            ui.postDelayed(hideDetail, 6000)
        }
    }

    private val hideDetail = Runnable { detailCard.visibility = View.GONE }

    override fun onReferencePointSet(index: Int) {
        runOnUiThread {
            if (index == 0) {
                toast("Point A set. Now tap point B.")
                return@runOnUiThread
            }
            toast("Reference points set")
            val load = pendingLoad
            if (load != null) {
                pendingLoad = null
                val a = renderer.refA
                val b = renderer.refB
                if (a != null && b != null) {
                    try {
                        val samples = mapStorage.load(load, a, b)
                        store.addAll(samples)
                        toast("Loaded ${samples.size} points from \"${load.name}\"")
                    } catch (e: Exception) {
                        toast("Couldn't load map: ${e.message}")
                    }
                }
            } else if (pendingSave) {
                pendingSave = false
                saveMap()
            }
        }
    }

    override fun onHint(text: String) {
        runOnUiThread { toast(text) }
    }

    override fun onRecordingStarted() {
        runOnUiThread { toast("Recording video… (More → Stop video recording)") }
    }

    override fun onRecordingStopped(file: File?, error: String?) {
        runOnUiThread {
            when {
                error != null -> toast("Video recording failed: $error")
                file == null -> toast("Video too short, nothing saved")
                FileExports.saveVideoToGallery(this, file) -> toast("Video saved to Gallery (Movies/WiFi AR Heatmap)")
                else -> FileExports.share(this, file, "video/mp4", "Share video")
            }
        }
    }

    // ------------------------------------------------------------------ helpers

    private fun hint(text: String) = toast(text)

    private fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show()
    }

    private fun hasPermission(p: String) =
        ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun currentDisplayRotation(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display?.rotation ?: Surface.ROTATION_0
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.rotation
        }

    /** Keeps panels clear of the status bar, notch and navigation bar. */
    private fun applyInsets() {
        val top = findViewById<View>(R.id.top_panel)
        val bottom = findViewById<View>(R.id.bottom_container)
        val base = (12 * resources.displayMetrics.density).toInt()
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            (top.layoutParams as ViewGroup.MarginLayoutParams).topMargin = base + bars.top
            (bottom.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin = base + bars.bottom
            top.requestLayout()
            bottom.requestLayout()
            insets
        }
    }
}
