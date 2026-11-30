package com.example.wifiar

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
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
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var surfaceView: GLSurfaceView
    private lateinit var statusText: TextView
    private lateinit var recordButton: Button
    private lateinit var renderer: ArRenderer
    private lateinit var wifi: WifiSampler

    private val store = SampleStore()
    private var session: Session? = null
    private var installRequested = false
    private var cameraPermissionDenied = false

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            if (results[Manifest.permission.CAMERA] != true) {
                cameraPermissionDenied = true
                statusText.text = "Camera permission is needed for the AR view.\nEnable it in Settings → Apps → WiFi AR Heatmap."
            }
            // If granted, onResume() runs again automatically and starts AR.
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        surfaceView = findViewById(R.id.surface_view)
        statusText = findViewById(R.id.status_text)
        recordButton = findViewById(R.id.record_button)
        applyInsets()

        wifi = WifiSampler(this)
        renderer = ArRenderer(store, wifi) { text -> runOnUiThread { statusText.text = text } }

        surfaceView.preserveEGLContextOnPause = true
        surfaceView.setEGLContextClientVersion(2)
        surfaceView.setEGLConfigChooser(8, 8, 8, 8, 16, 0)
        surfaceView.setRenderer(renderer)
        surfaceView.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        surfaceView.setWillNotDraw(false)

        recordButton.setOnClickListener {
            renderer.recording = !renderer.recording
            recordButton.setText(if (renderer.recording) R.string.pause else R.string.record)
        }
        findViewById<Button>(R.id.clear_button).setOnClickListener { store.clear() }
        findViewById<Button>(R.id.export_button).setOnClickListener { exportCsv() }
    }

    override fun onResume() {
        super.onResume()

        if (!hasCameraPermission()) {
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
        wifi.start()
    }

    override fun onPause() {
        super.onPause()
        wifi.stop()
        if (session != null) {
            surfaceView.onPause()
            session?.pause()
        }
    }

    override fun onDestroy() {
        renderer.session = null
        session?.close()
        session = null
        super.onDestroy()
    }

    /** Makes sure ARCore is installed, then creates and configures the AR session. */
    private fun createSession(): Boolean {
        try {
            when (ArCoreApk.getInstance().requestInstall(this, !installRequested)) {
                ArCoreApk.InstallStatus.INSTALL_REQUESTED -> {
                    installRequested = true
                    return false  // Play Store opens; onResume() is called again afterwards.
                }
                else -> Unit
            }

            val newSession = Session(this)
            val config = Config(newSession).apply {
                focusMode = Config.FocusMode.AUTO
                updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
                planeFindingMode = Config.PlaneFindingMode.DISABLED      // not needed: saves battery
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

    /** Saves all points to a CSV file and opens the share sheet (email, Drive, etc.). */
    private fun exportCsv() {
        val samples = store.copy()
        if (samples.isEmpty()) {
            Toast.makeText(this, "No points recorded yet", Toast.LENGTH_SHORT).show()
            return
        }
        val dir = File(cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, "wifi_heatmap_${System.currentTimeMillis()}.csv")
        file.bufferedWriter().use { w ->
            // x/y/z are metres from where the app started; y is up.
            w.write("time_ms,x_m,y_m,z_m,rssi_dbm\n")
            for (s in samples) {
                w.write(
                    String.format(Locale.US, "%d,%.3f,%.3f,%.3f,%d\n", s.timeMs, s.x, s.y, s.z, s.rssi)
                )
            }
        }
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        val share = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(share, "Export WiFi map"))
    }

    private fun hasCameraPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

    private fun currentDisplayRotation(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display?.rotation ?: Surface.ROTATION_0
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.rotation
        }

    /** Keeps the panels clear of the status bar, notch and navigation bar. */
    private fun applyInsets() {
        val top = statusText
        val bottom = findViewById<View>(R.id.bottom_panel)
        val baseMargin = (12 * resources.displayMetrics.density).toInt()
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            (top.layoutParams as ViewGroup.MarginLayoutParams).topMargin = baseMargin + bars.top
            (bottom.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin = baseMargin + bars.bottom
            top.requestLayout()
            bottom.requestLayout()
            insets
        }
    }
}
