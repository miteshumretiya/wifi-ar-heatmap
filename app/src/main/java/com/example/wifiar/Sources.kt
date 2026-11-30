package com.example.wifiar

import android.content.Context

/** All measurement sources in one place. */
class Sources(context: Context) {

    val wifi = WifiSampler(context)
    val mobile = MobileSampler(context)
    val bluetooth = BluetoothSampler(context)
    val magnetic = MagneticSampler(context)
    val speed = SpeedTester()

    private var activeMode: Mode? = null

    /** Starts what the mode needs. WiFi always runs (used by status and speed tests). */
    fun startFor(mode: Mode) {
        wifi.start()
        mobile.start()
        if (mode == Mode.MAGNETIC) magnetic.start() else magnetic.stop()
        if (mode == Mode.BLUETOOTH) bluetooth.start() else bluetooth.stop()
        activeMode = mode
    }

    fun stopAll() {
        wifi.stop()
        mobile.stop()
        magnetic.stop()
        bluetooth.stop()
        activeMode = null
    }

    fun live(mode: Mode): Reading? = when (mode) {
        Mode.WIFI -> wifi.reading()
        Mode.SPEED -> speed.lastResult?.let {
            Reading(it.mbps, wifi.ssid ?: "WiFi", "ping ${it.pingMs?.let { p -> "$p ms" } ?: "?"}")
        }
        Mode.MOBILE -> mobile.latest
        Mode.BLUETOOTH -> bluetooth.reading()
        Mode.MAGNETIC -> magnetic.reading()
    }

    /** Explains why [live] is null for this mode. */
    fun problem(mode: Mode): String = when (mode) {
        Mode.WIFI -> "Not connected to WiFi"
        Mode.SPEED -> when {
            wifi.latestRssi == null -> "Connect to WiFi to test speed"
            speed.busy -> "Testing speed…"
            speed.lastError != null -> "Speed test failed: ${speed.lastError}"
            else -> "Walk around: a speed test runs every 75 cm"
        }
        Mode.MOBILE -> mobile.problem ?: "Waiting for mobile signal…"
        Mode.BLUETOOTH -> bluetooth.problem ?: "Looking for Bluetooth devices…"
        Mode.MAGNETIC -> if (magnetic.available) "Waiting for sensor…" else "This phone has no magnetometer"
    }
}
