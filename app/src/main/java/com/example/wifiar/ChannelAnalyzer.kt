package com.example.wifiar

import android.net.wifi.ScanResult
import kotlin.math.abs

/** Turns a WiFi scan into a readable list of networks plus channel-congestion advice. */
object ChannelAnalyzer {

    data class Net(
        val ssid: String,
        val bssid: String,
        val level: Int,
        val freq: Int,
        val channel: Int,
        val band: String,
        val widthMhz: Int,
    )

    fun channelOf(freq: Int): Int = when {
        freq == 2484 -> 14
        freq in 2412..2472 -> (freq - 2407) / 5
        freq in 5150..5925 -> (freq - 5000) / 5
        freq in 5955..7115 -> (freq - 5950) / 5
        else -> -1
    }

    fun bandOf(freq: Int): String = when {
        freq < 3000 -> "2.4 GHz"
        freq < 5930 -> "5 GHz"
        else -> "6 GHz"
    }

    @Suppress("DEPRECATION")
    fun fromScan(results: List<ScanResult>): List<Net> = results.map { r ->
        val width = when (r.channelWidth) {
            ScanResult.CHANNEL_WIDTH_40MHZ -> 40
            ScanResult.CHANNEL_WIDTH_80MHZ -> 80
            ScanResult.CHANNEL_WIDTH_160MHZ, ScanResult.CHANNEL_WIDTH_80MHZ_PLUS_MHZ -> 160
            else -> if (r.channelWidth == 5) 320 else 20
        }
        Net(
            ssid = r.SSID?.takeUnless { it.isBlank() } ?: "(hidden)",
            bssid = r.BSSID ?: "",
            level = r.level,
            freq = r.frequency,
            channel = channelOf(r.frequency),
            band = bandOf(r.frequency),
            widthMhz = width,
        )
    }.sortedByDescending { it.level }

    /** Signal-weighted "load" a network puts on a channel: stronger neighbours matter more. */
    private fun weight(level: Int): Double = (level + 100).coerceAtLeast(1).toDouble()

    private fun block80(ch: Int): Int = if (ch >= 149) 1000 + (ch - 149) / 16 else (ch - 36) / 16

    data class Advice(val best24: Int?, val best5: Int?, val yourChannel: Int?, val yourBand: String?)

    fun advice(nets: List<Net>, currentBssid: String?): Advice {
        val nets24 = nets.filter { it.band == "2.4 GHz" }
        val nets5 = nets.filter { it.band == "5 GHz" }
        val best24 = if (nets24.isEmpty()) null else listOf(1, 6, 11).minByOrNull { c ->
            nets24.filter { abs(it.channel - c) <= 4 && it.bssid != currentBssid }.sumOf { weight(it.level) }
        }
        val candidates5 = listOf(36, 40, 44, 48, 149, 153, 157, 161)
        val best5 = if (nets5.isEmpty()) null else candidates5.minByOrNull { c ->
            nets5.filter { it.bssid != currentBssid }.sumOf {
                when {
                    it.channel == c -> weight(it.level)
                    it.widthMhz >= 80 && block80(it.channel) == block80(c) -> weight(it.level) * 0.5
                    else -> 0.0
                }
            }
        }
        val mine = nets.firstOrNull { it.bssid == currentBssid }
        return Advice(best24, best5, mine?.channel, mine?.band)
    }

    /** Multi-line report for the Networks dialog and the PDF. */
    fun report(nets: List<Net>, currentBssid: String?, maxNetworks: Int = 30): String {
        if (nets.isEmpty()) {
            return "No networks found yet.\n\nMake sure Location is turned on (Android needs it for WiFi scans) " +
                "and that the app has Location permission. Android allows about 4 scans every 2 minutes."
        }
        val sb = StringBuilder()
        sb.append("Nearby networks: ${nets.size}\n")
        for (band in listOf("2.4 GHz", "5 GHz", "6 GHz")) {
            val c = nets.count { it.band == band }
            if (c > 0) sb.append("  $band: $c\n")
        }
        sb.append('\n')
        for (n in nets.take(maxNetworks)) {
            val star = if (n.bssid == currentBssid) "★ " else "   "
            sb.append(star).append(n.ssid.take(22)).append('\n')
            sb.append("      ${n.level} dBm • ${n.band} ch ${n.channel} • ${n.widthMhz} MHz\n")
        }
        if (nets.size > maxNetworks) sb.append("   …and ${nets.size - maxNetworks} more\n")

        val a = advice(nets, currentBssid)
        sb.append("\nChannel advice\n")
        if (a.yourChannel != null) sb.append("Your network (★) uses ${a.yourBand} channel ${a.yourChannel}.\n")
        val ch24 = (1..13).associateWith { c -> nets.count { it.band == "2.4 GHz" && it.channel == c } }.filterValues { it > 0 }
        if (ch24.isNotEmpty()) sb.append("2.4 GHz networks per channel: ${ch24.entries.joinToString { "${it.key}:${it.value}" }}\n")
        a.best24?.let { sb.append("Least crowded 2.4 GHz channel: $it (use only 1, 6 or 11)\n") }
        a.best5?.let { sb.append("Least crowded 5 GHz channel: $it\n") }
        if (a.yourChannel != null && (a.yourChannel == a.best24 || a.yourChannel == a.best5)) {
            sb.append("You're already on the best channel. 👍\n")
        } else if (a.best24 != null || a.best5 != null) {
            sb.append("You can change the channel in your router's settings page.\n")
        }
        return sb.toString()
    }
}
