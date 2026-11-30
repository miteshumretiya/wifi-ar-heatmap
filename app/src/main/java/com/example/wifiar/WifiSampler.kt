package com.example.wifiar

import android.content.Context
import android.net.wifi.SupplicantState
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper

/**
 * Polls the signal strength (RSSI, in dBm) of the WiFi network the phone is connected to.
 *
 * Note: Android itself only refreshes this value every ~1-3 seconds, so walk slowly
 * for a detailed map.
 */
class WifiSampler(context: Context) {

    private val wifiManager =
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private val handler = Handler(Looper.getMainLooper())

    /** Latest RSSI in dBm, or null when not connected to WiFi. Read from any thread. */
    @Volatile
    var latestRssi: Int? = null
        private set

    /** Network name, or a placeholder if Android hides it (no location permission). */
    @Volatile
    var ssid: String? = null
        private set

    private val pollTask = object : Runnable {
        override fun run() {
            read()
            handler.postDelayed(this, POLL_INTERVAL_MS)
        }
    }

    fun start() {
        handler.removeCallbacks(pollTask)
        handler.post(pollTask)
    }

    fun stop() {
        handler.removeCallbacks(pollTask)
    }

    // connectionInfo is deprecated but remains the only way to poll RSSI continuously;
    // the newer NetworkCallback API only reports coarse threshold changes.
    @Suppress("DEPRECATION")
    private fun read() {
        val info: WifiInfo? = try {
            if (wifiManager.isWifiEnabled) wifiManager.connectionInfo else null
        } catch (e: SecurityException) {
            null
        }

        val rssi = info?.rssi
        if (info == null ||
            info.supplicantState != SupplicantState.COMPLETED ||
            rssi == null || rssi <= INVALID_RSSI || rssi >= 0
        ) {
            latestRssi = null
            ssid = null
            return
        }

        latestRssi = rssi
        ssid = info.ssid
            ?.removeSurrounding("\"")
            ?.takeUnless { it.isBlank() || it == WifiManager.UNKNOWN_SSID }
            ?: "WiFi (allow location to see its name)"
    }

    private companion object {
        const val POLL_INTERVAL_MS = 500L
        const val INVALID_RSSI = -127
    }
}
