package com.example.wifiar

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** Builds a PDF report: summary, a floor map per mode, problem areas and recommendations. */
object ReportGenerator {

    fun create(
        context: Context,
        store: SampleStore,
        settings: Settings,
        sources: Sources,
        refA: FloatArray?,
        refB: FloatArray?,
    ): File {
        val doc = PdfDocument()
        val w = PdfWriter(doc)
        w.newPage()

        w.text("WiFi AR Heatmap report", 22f, bold = true)
        w.text(
            DateFormat.getDateTimeInstance(DateFormat.LONG, DateFormat.SHORT).format(Date()) +
                "  •  ${Build.MANUFACTURER} ${Build.MODEL}",
            10f, color = Color.DKGRAY,
        )
        sources.wifi.ssid?.let { w.text("WiFi network: $it  ${sources.wifi.connectionDetail()}", 10f, color = Color.DKGRAY) }
        w.space(10f)

        val modes = Mode.values().filter { store.count(it) > 0 }
        if (modes.isEmpty()) {
            w.text("No measurements recorded yet. Walk around with the app open, then create the report again.", 12f)
        }

        val recommendations = ArrayList<String>()
        for (mode in modes) {
            val samples = store.copy(mode)
            val a = Analyzer.analyze(mode, samples, settings, store.version)
            val stats = a.stats ?: continue
            val scale = mode.scale(settings)

            w.ensure(330f)
            w.text(mode.title, 16f, bold = true)
            w.text(
                "${stats.count} measurements  •  min ${mode.format(stats.min)}  •  average ${mode.format(stats.avg)}" +
                    "  •  max ${mode.format(stats.max)}",
                10f,
            )
            w.text(String.format(Locale.US, "%.0f%% of the mapped area: %s", stats.problemPercent, mode.problemName), 10f)
            w.map(
                MapDrawer.Data(mode, samples, scale, a, null, null, refA, refB),
                260f,
            )
            w.text(legendText(mode, scale), 8f, color = Color.DKGRAY)
            w.space(8f)

            recommendations += adviceFor(mode, stats, a)
        }

        val scan = sources.wifi.lastScan
        if (scan.isNotEmpty()) {
            w.ensure(200f)
            w.text("Nearby networks & channels", 16f, bold = true)
            w.text(ChannelAnalyzer.report(ChannelAnalyzer.fromScan(scan), sources.wifi.bssid, maxNetworks = 15), 9f, mono = true)
            val adv = ChannelAnalyzer.advice(ChannelAnalyzer.fromScan(scan), sources.wifi.bssid)
            if (adv.yourChannel != null && adv.yourChannel != adv.best24 && adv.yourChannel != adv.best5) {
                val best = if (adv.yourBand == "2.4 GHz") adv.best24 else adv.best5
                if (best != null) recommendations += "Switch your router from channel ${adv.yourChannel} to channel $best: it's less crowded."
            }
            w.space(8f)
        }

        if (recommendations.isNotEmpty()) {
            w.ensure(120f)
            w.text("Recommendations", 16f, bold = true)
            for (r in recommendations) w.text("•  $r", 11f)
        }

        w.space(12f)
        w.text(
            "Map key: dots and tiles are coloured by value (see legend). Red outlines = problem areas. " +
                "R = estimated router, B = estimated Bluetooth device, blue star = suggested extender spot, " +
                "A/B = reference points. Map 'up' is the direction the phone faced when the app started. Grid: 1 m.",
            8f, color = Color.DKGRAY,
        )
        w.finish()

        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, "wifi_ar_report_${System.currentTimeMillis()}.pdf")
        file.outputStream().use { doc.writeTo(it) }
        doc.close()
        return file
    }

    private fun legendText(mode: Mode, scale: ValueScale): String =
        if (mode == Mode.MAGNETIC) "Colour: blue = ${mode.format(scale.min)} (normal) → red = ${mode.format(scale.max)} (strong)"
        else "Colour: red = ${mode.format(scale.min)} (weak) → yellow → green = ${mode.format(scale.max)} (strong)"

    private fun adviceFor(mode: Mode, stats: Stats, a: AnalysisResult): List<String> {
        val out = ArrayList<String>()
        when (mode) {
            Mode.WIFI -> {
                if (stats.problemPercent > 1f) {
                    out += String.format(Locale.US, "WiFi: %.0f%% of the area is a dead zone (below -75 dBm).", stats.problemPercent)
                } else {
                    out += "WiFi: coverage is good everywhere you mapped."
                }
                if (a.source != null) out += String.format(
                    Locale.US, "WiFi: the router is most likely at R on the map (model fit %.0f%%).", a.sourceConfidence * 100,
                )
                a.extenderNote?.let { out += "WiFi: $it" }
                if (stats.avg < -67f) out += "WiFi: move the router higher and more central, away from metal, mirrors and fish tanks."
            }
            Mode.SPEED -> {
                out += String.format(Locale.US, "Speed: average %.0f Mbps, slowest %.1f Mbps.", stats.avg, stats.min)
                if (stats.problemPercent > 1f) out += String.format(
                    Locale.US, "Speed: %.0f%% of the area is below 10 Mbps: video calls and 4K streaming may struggle there.",
                    stats.problemPercent,
                )
            }
            Mode.MOBILE -> {
                out += String.format(Locale.US, "Mobile: average %s (%s).", mode.format(stats.avg), mode.quality(stats.avg))
                if (stats.problemPercent > 1f) out += String.format(
                    Locale.US, "Mobile: %.0f%% of the area has poor coverage. Turn on WiFi calling for those rooms.",
                    stats.problemPercent,
                )
            }
            Mode.BLUETOOTH -> {
                if (a.source != null) out += "Bluetooth: the tracked device is most likely at B on the map."
                if (stats.problemPercent > 1f) out += String.format(
                    Locale.US, "Bluetooth: %.0f%% of the area is nearly out of range.", stats.problemPercent,
                )
            }
            Mode.MAGNETIC -> {
                if (stats.problemPercent > 1f) out += String.format(
                    Locale.US, "Magnetic: hotspots over %.0f%% of the area: likely wiring, steel or magnets. Take care drilling there.",
                    stats.problemPercent,
                )
                else out += "Magnetic: no strong magnetic hotspots found."
            }
        }
        return out
    }

    /** Minimal page-flowing text and map writer for PdfDocument (A4, points). */
    private class PdfWriter(private val doc: PdfDocument) {
        private val pageW = 595
        private val pageH = 842
        private val margin = 40f
        private var page: PdfDocument.Page? = null
        private var canvas: Canvas? = null
        private var pageNo = 0
        private var y = margin

        fun newPage() {
            page?.let { doc.finishPage(it) }
            pageNo++
            val p = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNo).create())
            page = p
            canvas = p.canvas
            y = margin
            val footer = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 8f; color = Color.GRAY }
            p.canvas.drawText("WiFi AR Heatmap  •  page $pageNo", margin, pageH - 20f, footer)
        }

        fun ensure(height: Float) {
            if (y + height > pageH - margin) newPage()
        }

        fun space(h: Float) {
            y += h
        }

        fun text(s: String, size: Float, bold: Boolean = false, color: Int = Color.BLACK, mono: Boolean = false) {
            val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = size
                this.color = color
                typeface = when {
                    mono -> Typeface.MONOSPACE
                    bold -> Typeface.DEFAULT_BOLD
                    else -> Typeface.DEFAULT
                }
            }
            val width = (pageW - 2 * margin).toInt()
            val layout = StaticLayout.Builder.obtain(s, 0, s.length, paint, width)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(0f, 1.1f)
                .build()
            // Split long text across pages line by line.
            var line = 0
            while (line < layout.lineCount) {
                ensure(layout.getLineBottom(line) - layout.getLineTop(line).toFloat())
                val c = canvas ?: return
                var last = line
                while (last + 1 < layout.lineCount &&
                    y + (layout.getLineBottom(last + 1) - layout.getLineTop(line)) <= pageH - margin
                ) last++
                c.save()
                c.translate(margin, y - layout.getLineTop(line))
                c.clipRect(0f, layout.getLineTop(line).toFloat(), width.toFloat(), layout.getLineBottom(last).toFloat())
                layout.draw(c)
                c.restore()
                y += (layout.getLineBottom(last) - layout.getLineTop(line)).toFloat()
                line = last + 1
            }
            y += size * 0.35f
        }

        fun map(data: MapDrawer.Data, height: Float) {
            ensure(height)
            val c = canvas ?: return
            val rect = RectF(margin, y, pageW - margin, y + height)
            MapDrawer.draw(c, rect, data, density = 1f)
            y += height + 4f
        }

        fun finish() {
            page?.let { doc.finishPage(it) }
            page = null
        }
    }
}
