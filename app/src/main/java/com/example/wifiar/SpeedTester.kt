package com.example.wifiar

import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.concurrent.Executors

/**
 * Quick internet speed test: ping (TCP connect time) + a 2-second download from
 * Cloudflare's speed-test server. Runs on a background thread.
 */
class SpeedTester {

    data class Result(val mbps: Float, val pingMs: Int?, val bytes: Long)

    private val executor = Executors.newSingleThreadExecutor()

    @Volatile var busy = false
        private set
    @Volatile var lastResult: Result? = null
        private set
    @Volatile var lastError: String? = null
        private set

    /** Starts a test unless one is running. [onDone] runs on the background thread. */
    fun start(onDone: (Result?) -> Unit) {
        if (busy) return
        busy = true
        executor.execute {
            val result = try {
                runTest().also { lastError = null }
            } catch (e: Exception) {
                lastError = e.message ?: e.javaClass.simpleName
                null
            }
            if (result != null) lastResult = result
            busy = false
            onDone(result)
        }
    }

    private fun runTest(): Result {
        val ping = measurePing()
        val conn = URL("https://$HOST/__down?bytes=$MAX_BYTES").openConnection() as HttpURLConnection
        conn.connectTimeout = 4000
        conn.readTimeout = 4000
        conn.useCaches = false
        conn.setRequestProperty("User-Agent", "WifiArHeatmap/2.0")
        try {
            return conn.inputStream.use { input ->
                val buf = ByteArray(64 * 1024)
                if (input.read(buf) < 0) throw IOException("No data received")
                val start = System.nanoTime()
                var total = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (System.nanoTime() - start > DURATION_NS) break
                }
                val secs = (System.nanoTime() - start) / 1e9
                if (secs <= 0.05 || total == 0L) throw IOException("Test too short")
                val mbps = (total * 8.0 / secs / 1e6).toFloat()
                Result(mbps, ping, total)
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun measurePing(): Int? = try {
        val address = InetAddress.getByName(HOST)
        val times = (1..3).mapNotNull {
            val socket = Socket()
            try {
                val t0 = System.nanoTime()
                socket.connect(InetSocketAddress(address, 443), 2000)
                ((System.nanoTime() - t0) / 1_000_000).toInt()
            } catch (e: IOException) {
                null
            } finally {
                try { socket.close() } catch (_: IOException) {}
            }
        }
        times.minOrNull()
    } catch (e: Exception) {
        null
    }

    private companion object {
        const val HOST = "speed.cloudflare.com"
        const val MAX_BYTES = 25_000_000
        const val DURATION_NS = 2_000_000_000L
    }
}
