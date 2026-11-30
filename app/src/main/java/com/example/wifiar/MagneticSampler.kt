package com.example.wifiar

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.sqrt

/**
 * Reads the magnetometer (compass sensor). Earth's field is ~25-65 µT; much higher values
 * mean magnets, steel or current-carrying wiring nearby. This is a magnetic field, not radio.
 */
class MagneticSampler(context: Context) : SensorEventListener {

    private val sensorManager =
        context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val sensor: Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
    private var listening = false

    @Volatile var microTesla: Float? = null
        private set

    val available: Boolean get() = sensor != null

    fun start() {
        val s = sensor ?: return
        if (listening) return
        sensorManager?.registerListener(this, s, SensorManager.SENSOR_DELAY_GAME)
        listening = true
    }

    fun stop() {
        if (!listening) return
        sensorManager?.unregisterListener(this)
        listening = false
    }

    override fun onSensorChanged(event: SensorEvent) {
        val x = event.values[0]
        val y = event.values[1]
        val z = event.values[2]
        val m = sqrt(x * x + y * y + z * z)
        microTesla = microTesla?.let { it * 0.8f + m * 0.2f } ?: m
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    fun reading(): Reading? {
        val m = microTesla ?: return null
        val detail = if (m > 100f) "Strong: metal, magnets or wiring nearby" else "Earth's field is about 25–65 µT"
        return Reading(m, "Magnetometer", detail)
    }
}
