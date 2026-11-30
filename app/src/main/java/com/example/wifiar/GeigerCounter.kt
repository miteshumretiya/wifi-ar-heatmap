package com.example.wifiar

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/** Clicks (and buzzes) faster as the signal gets stronger, like a Geiger counter. */
class GeigerCounter(context: Context, private val strength: () -> Float?) {

    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    @Volatile private var running = false
    private var thread: Thread? = null

    val isRunning: Boolean get() = running

    fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "geiger").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        running = false
        thread?.interrupt()
        thread = null
    }

    private fun loop() {
        val tone = try {
            ToneGenerator(AudioManager.STREAM_MUSIC, 70)
        } catch (e: RuntimeException) {
            null
        }
        try {
            while (running) {
                val t = strength()
                if (t == null) {
                    Thread.sleep(300)
                    continue
                }
                tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 18)
                buzz()
                // 1 click/second when weak, ~16 clicks/second when strong.
                Thread.sleep((1000 - 940 * t.coerceIn(0f, 1f)).toLong())
            }
        } catch (_: InterruptedException) {
        } finally {
            tone?.release()
        }
    }

    private fun buzz() {
        val v = vibrator ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v.vibrate(VibrationEffect.createOneShot(12, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(12)
            }
        } catch (_: Exception) {
        }
    }
}
