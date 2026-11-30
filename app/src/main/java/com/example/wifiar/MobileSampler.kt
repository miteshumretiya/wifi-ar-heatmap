package com.example.wifiar

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.telephony.CellSignalStrengthCdma
import android.telephony.CellSignalStrengthGsm
import android.telephony.CellSignalStrengthLte
import android.telephony.CellSignalStrengthNr
import android.telephony.CellSignalStrengthTdscdma
import android.telephony.CellSignalStrengthWcdma
import android.telephony.TelephonyManager
import androidx.annotation.RequiresApi

/** Reads mobile network signal strength (4G RSRP / 5G SS-RSRP etc.) once a second. */
class MobileSampler(context: Context) {

    private val tm = context.applicationContext.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
    private val handler = Handler(Looper.getMainLooper())

    @Volatile var latest: Reading? = null
        private set

    /** Why there's no reading, if known. */
    @Volatile var problem: String? = null
        private set

    private val pollTask = object : Runnable {
        override fun run() {
            read()
            handler.postDelayed(this, 1000L)
        }
    }

    fun start() {
        handler.removeCallbacks(pollTask)
        handler.post(pollTask)
    }

    fun stop() {
        handler.removeCallbacks(pollTask)
    }

    private fun read() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            latest = null
            problem = "Mobile signal mapping needs Android 10 or newer"
            return
        }
        if (tm == null) {
            latest = null
            problem = "This device has no mobile network"
            return
        }
        readQ(tm)
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun readQ(tm: TelephonyManager) {
        val ss = try { tm.signalStrength } catch (_: Exception) { null }
        if (ss == null) {
            latest = null
            problem = "No mobile signal (no SIM or airplane mode?)"
            return
        }
        var bestType: String? = null
        var bestDbm = 0
        for (c in ss.cellSignalStrengths) {
            val dbm = c.dbm
            if (dbm == Int.MAX_VALUE || dbm >= 0 || dbm < -150) continue
            val type = when (c) {
                is CellSignalStrengthNr -> "5G"
                is CellSignalStrengthLte -> "4G"
                is CellSignalStrengthWcdma, is CellSignalStrengthTdscdma -> "3G"
                is CellSignalStrengthGsm, is CellSignalStrengthCdma -> "2G"
                else -> "Mobile"
            }
            // Prefer 5G when the phone reports both (5G non-standalone).
            if (bestType == null || type == "5G") {
                bestType = type
                bestDbm = dbm
            }
        }
        if (bestType == null) {
            latest = null
            problem = "No mobile signal (no SIM or airplane mode?)"
            return
        }
        val operator = tm.networkOperatorName?.takeUnless { it.isBlank() } ?: "Mobile network"
        latest = Reading(bestDbm.toFloat(), operator, "$bestType • ${ss.level}/4 bars")
        problem = null
    }
}
