package com.example.wifiar

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.SystemClock
import java.util.concurrent.ConcurrentHashMap

/** Scans for Bluetooth Low Energy devices and tracks the signal of one chosen device. */
class BluetoothSampler(context: Context) {

    data class Device(val address: String, val name: String, val rssi: Float, val lastSeen: Long)

    private val adapter =
        (context.applicationContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
    private val devices = ConcurrentHashMap<String, Device>()
    private var scanning = false

    /** Address of the device being mapped. Chosen automatically (strongest) if null. */
    @Volatile var targetAddress: String? = null

    @Volatile var problem: String? = null
        private set

    private val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) = handle(result)
        override fun onBatchScanResults(results: MutableList<ScanResult>) = results.forEach { handle(it) }
        override fun onScanFailed(errorCode: Int) {
            problem = "Bluetooth scan failed (code $errorCode). Try again in 30 s."
            scanning = false
        }
    }

    private fun handle(r: ScanResult) {
        val address = r.device?.address ?: return
        val old = devices[address]
        val name = r.scanRecord?.deviceName?.takeUnless { it.isBlank() } ?: old?.name ?: "Unnamed device"
        // Smooth the very noisy Bluetooth RSSI.
        val rssi = if (old != null) old.rssi * 0.7f + r.rssi * 0.3f else r.rssi.toFloat()
        devices[address] = Device(address, name, rssi, SystemClock.elapsedRealtime())
    }

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (scanning) return true
        val a = adapter
        if (a == null) {
            problem = "This phone has no Bluetooth"
            return false
        }
        if (!a.isEnabled) {
            problem = "Turn on Bluetooth to map Bluetooth signal"
            return false
        }
        val scanner = a.bluetoothLeScanner
        if (scanner == null) {
            problem = "Bluetooth scanner unavailable"
            return false
        }
        return try {
            val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
            scanner.startScan(null, settings, callback)
            scanning = true
            problem = null
            true
        } catch (e: SecurityException) {
            problem = "Bluetooth permission is needed"
            false
        } catch (e: Exception) {
            problem = "Bluetooth scan failed: ${e.message}"
            false
        }
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        if (!scanning) return
        try {
            adapter?.bluetoothLeScanner?.stopScan(callback)
        } catch (_: Exception) {
        }
        scanning = false
    }

    /** Devices seen in the last 15 seconds, strongest first. */
    fun recentDevices(): List<Device> {
        val now = SystemClock.elapsedRealtime()
        return devices.values.filter { now - it.lastSeen < 15_000 }.sortedByDescending { it.rssi }
    }

    fun reading(): Reading? {
        if (targetAddress == null) targetAddress = recentDevices().firstOrNull()?.address
        val d = targetAddress?.let { devices[it] } ?: return null
        if (SystemClock.elapsedRealtime() - d.lastSeen > 5_000) return null
        return Reading(d.rssi, d.name, d.address)
    }

    fun targetName(): String? = targetAddress?.let { devices[it]?.name }
}
