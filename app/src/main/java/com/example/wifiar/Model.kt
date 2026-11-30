package com.example.wifiar

import android.graphics.Color
import java.util.Locale
import kotlin.math.ln
import kotlin.math.roundToInt

/** What the app is currently mapping. */
enum class Mode(val title: String, val shortName: String, val unit: String) {
    WIFI("WiFi signal", "WiFi", "dBm"),
    SPEED("WiFi speed", "Speed", "Mbps"),
    MOBILE("Mobile signal", "Mobile", "dBm"),
    BLUETOOTH("Bluetooth", "Bluetooth", "dBm"),
    MAGNETIC("Magnetic field", "Magnetic", "µT");

    /** Colour scale for this mode (some ends are user-adjustable in Settings). */
    fun scale(s: Settings): ValueScale = when (this) {
        WIFI -> ValueScale(s.wifiWeak.toFloat(), s.wifiStrong.toFloat(), Palette.SIGNAL)
        SPEED -> ValueScale(0f, s.speedMax.toFloat(), Palette.SIGNAL, logarithmic = true)
        MOBILE -> ValueScale(-120f, -75f, Palette.SIGNAL)
        BLUETOOTH -> ValueScale(-100f, -45f, Palette.SIGNAL)
        MAGNETIC -> ValueScale(25f, 200f, Palette.HEAT)
    }

    fun format(v: Float): String = when (this) {
        SPEED -> String.format(Locale.US, "%.1f Mbps", v)
        MAGNETIC -> String.format(Locale.US, "%.0f µT", v)
        else -> "${v.roundToInt()} dBm"
    }

    fun quality(v: Float): String = when (this) {
        WIFI -> when {
            v >= -50 -> "Excellent"; v >= -60 -> "Good"; v >= -70 -> "Fair"; v >= -80 -> "Weak"; else -> "Very weak"
        }
        SPEED -> when {
            v >= 100 -> "Excellent"; v >= 50 -> "Good"; v >= 20 -> "OK"; v >= 5 -> "Slow"; else -> "Very slow"
        }
        MOBILE -> when {
            v >= -85 -> "Excellent"; v >= -95 -> "Good"; v >= -105 -> "Fair"; v >= -115 -> "Weak"; else -> "Very weak"
        }
        BLUETOOTH -> when {
            v >= -60 -> "Very close"; v >= -75 -> "Near"; v >= -90 -> "Far"; else -> "Very far"
        }
        MAGNETIC -> when {
            v < 70 -> "Normal"; v < 150 -> "Elevated"; else -> "Strong"
        }
    }

    /** True if this reading counts as a problem spot (dead zone, slow spot, magnetic hotspot). */
    fun isProblem(v: Float): Boolean = when (this) {
        WIFI -> v < -75
        SPEED -> v < 10
        MOBILE -> v < -110
        BLUETOOTH -> v < -90
        MAGNETIC -> v > 100
    }

    val problemName: String
        get() = when (this) {
            WIFI -> "dead zones (below -75 dBm)"
            SPEED -> "slow spots (below 10 Mbps)"
            MOBILE -> "poor coverage (below -110 dBm)"
            BLUETOOTH -> "out-of-range spots (below -90 dBm)"
            MAGNETIC -> "magnetic hotspots (above 100 µT)"
        }

    /** Modes where the app can estimate where the transmitter is. */
    val supportsFinder: Boolean get() = this == WIFI || this == BLUETOOTH

    val sourceName: String get() = if (this == BLUETOOTH) "Device" else "Router"
}

enum class Palette { SIGNAL, HEAT }

data class ValueScale(
    val min: Float,
    val max: Float,
    val palette: Palette,
    val logarithmic: Boolean = false,
) {
    /** 0 at [min], 1 at [max]. */
    fun normalize(v: Float): Float {
        val t = if (logarithmic) {
            val lo = ln(1f + maxOf(min, 0f))
            val hi = ln(1f + maxOf(max, 0f))
            (ln(1f + maxOf(v, 0f)) - lo) / (hi - lo)
        } else {
            (v - min) / (max - min)
        }
        return t.coerceIn(0f, 1f)
    }

    fun colorInt(v: Float): Int = Colors.colorAt(palette, normalize(v))

    fun writeRgb(v: Float, out: FloatArray, offset: Int = 0) {
        val c = colorInt(v)
        out[offset] = Color.red(c) / 255f
        out[offset + 1] = Color.green(c) / 255f
        out[offset + 2] = Color.blue(c) / 255f
    }
}

object Colors {
    /** SIGNAL: red -> yellow -> green. HEAT: blue -> cyan -> green -> yellow -> red. */
    fun colorAt(palette: Palette, t: Float): Int {
        val hue = when (palette) {
            Palette.SIGNAL -> 120f * t
            Palette.HEAT -> 240f * (1f - t)
        }
        return Color.HSVToColor(floatArrayOf(hue, 1f, 1f))
    }

    fun gradient(palette: Palette, steps: Int = 7): IntArray =
        IntArray(steps) { colorAt(palette, it / (steps - 1f)) }
}

/** One measurement at one place. Coordinates are metres in ARCore world space (y is up). */
data class Sample(
    val x: Float,
    val y: Float,
    val z: Float,
    val mode: Mode,
    val value: Float,
    val timeMs: Long,
    val label: String,
    val detail: String,
)

/** A live value from a sensor, before it's placed in space. */
data class Reading(val value: Float, val label: String, val detail: String)
