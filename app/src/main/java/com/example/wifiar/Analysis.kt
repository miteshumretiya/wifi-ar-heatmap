package com.example.wifiar

import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.roundToInt

/** Smooth 2D grid (top-down, x/z) of interpolated values. Identity-compared on purpose. */
class HeatGrid(
    val cellSize: Float,
    val xs: FloatArray,
    val zs: FloatArray,
    val values: FloatArray,
) {
    val size: Int get() = values.size
}

data class Stats(
    val count: Int,
    val min: Float,
    val max: Float,
    val avg: Float,
    /** Share of the mapped area (heatmap cells) that is a problem spot, 0..100. */
    val problemPercent: Float,
)

class AnalysisResult(
    val mode: Mode,
    val sampleVersion: Int,
    val settingsVersion: Int,
    val grid: HeatGrid?,
    val stats: Stats?,
    /** Estimated transmitter position (x, y, z) or null. */
    val source: FloatArray?,
    /** 0..1: how well the radio model fits the measurements. */
    val sourceConfidence: Float,
    val sourceNote: String?,
    /** Recommended extender position (x, y, z) or null. */
    val extender: FloatArray?,
    val extenderNote: String?,
)

object Analyzer {

    private const val MAX_CELLS = 15_000
    private const val MAX_FIT_SAMPLES = 400

    fun analyze(mode: Mode, samples: List<Sample>, settings: Settings, sampleVersion: Int): AnalysisResult {
        val grid = heatGrid(samples, settings.cellSizeCm / 100f)
        val stats = stats(mode, samples, grid)
        var source: FloatArray? = null
        var confidence = 0f
        var sourceNote: String? = null
        if (mode.supportsFinder) {
            val fit = estimateSource(samples)
            if (fit != null) {
                source = fit.first
                confidence = fit.second
                sourceNote = String.format(
                    Locale.US, "Estimated %s position found (model fit %.0f%%)",
                    mode.sourceName.lowercase(Locale.US), confidence * 100,
                )
            } else {
                sourceNote = "Walk at least 2–3 m in different directions to locate the " +
                    mode.sourceName.lowercase(Locale.US)
            }
        }
        var extender: FloatArray? = null
        var extenderNote: String? = null
        if (mode == Mode.WIFI) {
            val rec = recommendExtender(grid, source, samples)
            extender = rec.first
            extenderNote = rec.second
        }
        return AnalysisResult(
            mode, sampleVersion, settings.version, grid, stats,
            source, confidence, sourceNote, extender, extenderNote,
        )
    }

    fun stats(mode: Mode, samples: List<Sample>, grid: HeatGrid?): Stats? {
        if (samples.isEmpty()) return null
        var mn = Float.MAX_VALUE
        var mx = -Float.MAX_VALUE
        var sum = 0.0
        for (s in samples) {
            if (s.value < mn) mn = s.value
            if (s.value > mx) mx = s.value
            sum += s.value
        }
        val problem = if (grid != null && grid.size > 0) {
            grid.values.count { mode.isProblem(it) } * 100f / grid.size
        } else {
            samples.count { mode.isProblem(it.value) } * 100f / samples.size
        }
        return Stats(samples.size, mn, mx, (sum / samples.size).toFloat(), problem)
    }

    /** Inverse-distance-weighted interpolation of samples onto a top-down grid. */
    fun heatGrid(samples: List<Sample>, cellSizeM: Float): HeatGrid? {
        if (samples.isEmpty()) return null
        var minX = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var minZ = Float.MAX_VALUE
        var maxZ = -Float.MAX_VALUE
        for (s in samples) {
            if (s.x < minX) minX = s.x
            if (s.x > maxX) maxX = s.x
            if (s.z < minZ) minZ = s.z
            if (s.z > maxZ) maxZ = s.z
        }
        val pad = 0.5f
        minX -= pad; maxX += pad; minZ -= pad; maxZ += pad
        var cs = cellSizeM.coerceAtLeast(0.05f)
        while (((maxX - minX) / cs) * ((maxZ - minZ) / cs) > MAX_CELLS) cs *= 1.25f
        val radius = max(0.6f, cs * 2.5f)
        val r2 = radius * radius

        // Spatial hash so each cell only looks at nearby samples.
        val buckets = HashMap<Long, MutableList<Sample>>()
        fun key(ix: Int, iz: Int) = (ix.toLong() shl 32) xor (iz.toLong() and 0xffffffffL)
        for (s in samples) {
            buckets.getOrPut(key(floor(s.x / radius).toInt(), floor(s.z / radius).toInt())) { ArrayList() }.add(s)
        }

        val nx = ceil((maxX - minX) / cs).toInt()
        val nz = ceil((maxZ - minZ) / cs).toInt()
        val xs = FloatArray(nx * nz)
        val zs = FloatArray(nx * nz)
        val vs = FloatArray(nx * nz)
        var n = 0
        for (ix in 0 until nx) {
            val cx = minX + (ix + 0.5f) * cs
            val bx = floor(cx / radius).toInt()
            for (iz in 0 until nz) {
                val cz = minZ + (iz + 0.5f) * cs
                val bz = floor(cz / radius).toInt()
                var wSum = 0.0
                var vSum = 0.0
                for (dx in -1..1) for (dz in -1..1) {
                    val list = buckets[key(bx + dx, bz + dz)] ?: continue
                    for (s in list) {
                        val ddx = s.x - cx
                        val ddz = s.z - cz
                        val d2 = ddx * ddx + ddz * ddz
                        if (d2 <= r2) {
                            val w = 1.0 / (d2 + 0.01)
                            wSum += w
                            vSum += w * s.value
                        }
                    }
                }
                if (wSum > 0) {
                    xs[n] = cx
                    zs[n] = cz
                    vs[n] = (vSum / wSum).toFloat()
                    n++
                }
            }
        }
        if (n == 0) return null
        return HeatGrid(cs, xs.copyOf(n), zs.copyOf(n), vs.copyOf(n))
    }

    /**
     * Finds where the transmitter most likely is by fitting the log-distance path-loss model
     * rssi = P0 - 10·n·log10(d) at every point of a search grid and keeping the best fit.
     * Returns (x, y, z) and a 0..1 fit quality, or null if there isn't enough data.
     */
    fun estimateSource(all: List<Sample>): Pair<FloatArray, Float>? {
        if (all.size < 25) return null
        val step = max(1, all.size / MAX_FIT_SAMPLES)
        val samples = all.filterIndexed { i, _ -> i % step == 0 }
        val n = samples.size
        val px = FloatArray(n) { samples[it].x }
        val pz = FloatArray(n) { samples[it].z }
        val r = FloatArray(n) { samples[it].value }
        val meanY = samples.map { it.y }.average().toFloat()

        val minX = px.min(); val maxX = px.max()
        val minZ = pz.min(); val maxZ = pz.max()
        if (hypot(maxX - minX, maxZ - minZ) < 2f) return null

        val meanR = r.average().toFloat()
        var sst = 0.0
        for (v in r) sst += (v - meanR) * (v - meanR)
        if (sst < 1.0) return null

        val expand = 5f
        val gx0 = minX - expand
        val gz0 = minZ - expand
        val spanX = maxX - minX + 2 * expand
        val spanZ = maxZ - minZ + 2 * expand
        val gStep = max(0.25f, max(spanX, spanZ) / 100f)
        val nGx = (spanX / gStep).toInt() + 1
        val nGz = (spanZ / gStep).toInt() + 1

        val l = FloatArray(n)
        var bestSse = Double.MAX_VALUE
        var bestX = 0f
        var bestZ = 0f
        for (gi in 0 until nGx) {
            val gx = gx0 + gi * gStep
            for (gj in 0 until nGz) {
                val gz = gz0 + gj * gStep
                var meanL = 0.0
                for (i in 0 until n) {
                    val dx = px[i] - gx
                    val dz = pz[i] - gz
                    // 10·log10(d) with d = sqrt(dx²+dz²+0.25); the +0.25 avoids log(0).
                    l[i] = 5f * log10(dx * dx + dz * dz + 0.25f)
                    meanL += l[i]
                }
                meanL /= n
                var sxx = 0.0
                var sxy = 0.0
                for (i in 0 until n) {
                    val dl = l[i] - meanL
                    sxx += dl * dl
                    sxy += dl * (r[i] - meanR)
                }
                if (sxx < 1e-6) continue
                val pathLoss = (-(sxy / sxx)).coerceIn(1.5, 5.0)
                val p0 = meanR + pathLoss * meanL
                var sse = 0.0
                for (i in 0 until n) {
                    val e = r[i] - (p0 - pathLoss * l[i])
                    sse += e * e
                }
                if (sse < bestSse) {
                    bestSse = sse
                    bestX = gx
                    bestZ = gz
                }
            }
        }
        val r2 = (1.0 - bestSse / sst).toFloat()
        if (r2 < 0.25f) return null
        return floatArrayOf(bestX, meanY, bestZ) to r2.coerceIn(0f, 1f)
    }

    /**
     * Classic extender advice: put it roughly halfway between the router and the weak area,
     * where the signal is still decent (about -55 to -67 dBm).
     */
    fun recommendExtender(grid: HeatGrid?, source: FloatArray?, samples: List<Sample>): Pair<FloatArray?, String?> {
        if (grid == null || samples.size < 20) return null to null
        var wx = 0.0
        var wz = 0.0
        var deadCount = 0
        for (i in 0 until grid.size) {
            if (Mode.WIFI.isProblem(grid.values[i])) {
                wx += grid.xs[i]; wz += grid.zs[i]; deadCount++
            }
        }
        if (deadCount == 0) {
            return null to "No dead zones found in the mapped area: you probably don't need an extender."
        }
        wx /= deadCount
        wz /= deadCount

        val (rx, rz) = if (source != null) {
            source[0] to source[2]
        } else {
            var bi = 0
            for (i in 0 until grid.size) if (grid.values[i] > grid.values[bi]) bi = i
            grid.xs[bi] to grid.zs[bi]
        }
        val mx = (rx + wx.toFloat()) / 2f
        val mz = (rz + wz.toFloat()) / 2f

        var best = -1
        var bestD = Float.MAX_VALUE
        for (i in 0 until grid.size) {
            val v = grid.values[i]
            if (v < -67f || v > -55f) continue
            val d = hypot(grid.xs[i] - mx, grid.zs[i] - mz)
            if (d < bestD) { bestD = d; best = i }
        }
        if (best < 0) {
            return null to "Weak areas found, but no spot with -55 to -67 dBm between them and the router yet. Map more of the space in between."
        }
        val y = samples.map { it.y }.average().toFloat()
        val v = grid.values[best].roundToInt()
        return floatArrayOf(grid.xs[best], y, grid.zs[best]) to
            "Best extender spot: the blue star. It still gets about $v dBm and sits between the router and the weak area."
    }
}
