package com.example.wifiar

import android.content.Context

/** User preferences, saved between launches. Fields are read from the render thread. */
class Settings(context: Context) {

    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    @Volatile var dotSizeCm = prefs.getInt("dotSizeCm", 6)
    @Volatile var spacingCm = prefs.getInt("spacingCm", 10)
    @Volatile var cellSizeCm = prefs.getInt("cellSizeCm", 25)
    @Volatile var heatOpacity = prefs.getInt("heatOpacity", 55)
    @Volatile var wifiWeak = prefs.getInt("wifiWeak", -90)
    @Volatile var wifiStrong = prefs.getInt("wifiStrong", -30)
    @Volatile var speedMax = prefs.getInt("speedMax", 300)
    @Volatile var showDots = prefs.getBoolean("showDots", true)
    @Volatile var showHeatmap = prefs.getBoolean("showHeatmap", true)
    @Volatile var showFinder = prefs.getBoolean("showFinder", true)
    @Volatile var showExtender = prefs.getBoolean("showExtender", true)
    @Volatile var autoSpeedTest = prefs.getBoolean("autoSpeedTest", true)

    /** Changes whenever settings are saved, so renderers know to rebuild. */
    @Volatile var version = 0
        private set

    fun save() {
        prefs.edit()
            .putInt("dotSizeCm", dotSizeCm)
            .putInt("spacingCm", spacingCm)
            .putInt("cellSizeCm", cellSizeCm)
            .putInt("heatOpacity", heatOpacity)
            .putInt("wifiWeak", wifiWeak)
            .putInt("wifiStrong", wifiStrong)
            .putInt("speedMax", speedMax)
            .putBoolean("showDots", showDots)
            .putBoolean("showHeatmap", showHeatmap)
            .putBoolean("showFinder", showFinder)
            .putBoolean("showExtender", showExtender)
            .putBoolean("autoSpeedTest", autoSpeedTest)
            .apply()
        version++
    }
}
