package com.example.wifiar

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.ScanResult
import android.net.wifi.SupplicantState
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat

/**
 * Polls the signal strength (RSSI, dBm) of the connected WiFi network and runs scans of
 * nearby networks. Android refreshes RSSI only every ~1-3 s, so walk slowly.
 */
class WifiSampler(context: Context) {

    private val appContext = context.applicationContext
    private val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private val handler = Handler(Looper.getMainLooper())

    @Volatile var latestRssi: Int? = null
        private set
    @Volatile var ssid: String? = null
        private set
    @Volatile var bssid: String? = null
        private set
    @Volatile var frequencyMhz: Int = 0
        private set
    @Volatile var linkSpeedMbps: Int = 0
        private set

    /** Most recent scan of nearby networks (empty until a scan has run). */
    @Volatile var lastScan: List<ScanResult> = emptyList()
        private set
    @Volatile var lastScanTimeMs: Long = 0
        private set

    private var scanListener: ((List<ScanResult>) -> Unit)? = null
    private var receiverRegistered = false
    private val scanReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            readScanResults()
            scanListener?.invoke(lastScan)
        }
    }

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
        if (receiverRegistered) {
            try { appContext.unregisterReceiver(scanReceiver) } catch (_: Exception) {}
            receiverRegistered = false
        }
        scanListener = null
    }

    /** Live reading for the WiFi signal mode. */
    fun reading(): Reading? {
        val rssi = latestRssi ?: return null
        return Reading(rssi.toFloat(), ssid ?: "WiFi", connectionDetail())
    }

    fun connectionDetail(): String {
        val f = frequencyMhz
        if (f <= 0) return ""
        val ch = ChannelAnalyzer.channelOf(f)
        val link = if (linkSpeedMbps > 0) " • $linkSpeedMbps Mbps link" else ""
        return "${ChannelAnalyzer.bandOf(f)} • ch $ch$link"
    }

    /**
     * Starts a scan of nearby networks. [onResults] is called with cached results right away
     * and again when fresh results arrive. Android allows only ~4 scans per 2 minutes.
     */
    @SuppressLint("MissingPermission")
    fun requestScan(onResults: (List<ScanResult>) -> Unit) {
        scanListener = onResults
        if (!receiverRegistered) {
            ContextCompat.registerReceiver(
                appContext, scanReceiver,
                IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION),
                ContextCompat.RECEIVER_EXPORTED,
            )
            receiverRegistered = true
        }
        try {
            @Suppress("DEPRECATION")
            wifiManager.startScan()
        } catch (_: Exception) {
        }
        readScanResults()
        onResults(lastScan)
    }

    fun stopScanUpdates() {
        scanListener = null
    }

    @SuppressLint("MissingPermission")
    private fun readScanResults() {
        val results = try { wifiManager.scanResults } catch (_: SecurityException) { null }
        if (!results.isNullOrEmpty()) {
            lastScan = ArrayList(results)
            lastScanTimeMs = System.currentTimeMillis()
        }
    }

    // connectionInfo is deprecated but is still the only way to poll RSSI continuously.
    @Suppress("DEPRECATION")
    private fun read() {
        val info: WifiInfo? = try {
            if (wifiManager.isWifiEnabled) wifiManager.connectionInfo else null
        } catch (_: SecurityException) {
            null
        }

        val rssi = info?.rssi
        if (info == null ||
            info.supplicantState != SupplicantState.COMPLETED ||
            rssi == null || rssi <= INVALID_RSSI || rssi >= 0
        ) {
            latestRssi = null
            ssid = null
            bssid = null
            frequencyMhz = 0
            linkSpeedMbps = 0
            return
        }

        latestRssi = rssi
        frequencyMhz = info.frequency
        linkSpeedMbps = info.linkSpeed
        bssid = info.bssid?.takeUnless { it == "02:00:00:00:00:00" }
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
