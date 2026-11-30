package com.example.wifiar

import android.graphics.Color

/** Maps WiFi signal strength to a colour: red (weak) -> yellow -> green (strong). */
object RssiColors {
    const val WEAK_DBM = -90
    const val STRONG_DBM = -30

    private val hsv = FloatArray(3)

    /** Writes r, g, b (0..1) for [rssi] into [out] starting at [offset]. */
    fun writeRgb(rssi: Int, out: FloatArray, offset: Int = 0) {
        val t = ((rssi - WEAK_DBM).toFloat() / (STRONG_DBM - WEAK_DBM)).coerceIn(0f, 1f)
        hsv[0] = 120f * t   // hue 0 = red, 60 = yellow, 120 = green
        hsv[1] = 1f
        hsv[2] = 1f
        val c = Color.HSVToColor(hsv)
        out[offset] = Color.red(c) / 255f
        out[offset + 1] = Color.green(c) / 255f
        out[offset + 2] = Color.blue(c) / 255f
    }

    fun label(rssi: Int): String = when {
        rssi >= -50 -> "Excellent"
        rssi >= -60 -> "Good"
        rssi >= -70 -> "Fair"
        rssi >= -80 -> "Weak"
        else -> "Very weak"
    }
}
