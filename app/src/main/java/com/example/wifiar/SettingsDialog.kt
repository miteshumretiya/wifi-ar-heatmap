package com.example.wifiar

import android.app.AlertDialog
import android.content.Context
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView

/** Simple settings screen built in code: sliders and checkboxes. */
object SettingsDialog {

    fun show(context: Context, settings: Settings, onSaved: () -> Unit) {
        val dp = context.resources.displayMetrics.density
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (8 * dp).toInt(), (20 * dp).toInt(), (8 * dp).toInt())
        }

        // Values are edited on a copy and applied on Save.
        var dot = settings.dotSizeCm
        var spacing = settings.spacingCm
        var cell = settings.cellSizeCm
        var opacity = settings.heatOpacity
        var weak = settings.wifiWeak
        var strong = settings.wifiStrong
        var speedMax = settings.speedMax

        fun slider(title: String, min: Int, max: Int, value: Int, fmt: (Int) -> String, onChange: (Int) -> Unit) {
            val label = TextView(context).apply {
                text = "$title: ${fmt(value)}"
                textSize = 14f
                setPadding(0, (12 * dp).toInt(), 0, 0)
            }
            val bar = SeekBar(context).apply {
                this.max = max - min
                progress = value - min
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                        val v = p + min
                        label.text = "$title: ${fmt(v)}"
                        onChange(v)
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                    override fun onStopTrackingTouch(sb: SeekBar?) = Unit
                })
            }
            root.addView(label)
            root.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        fun check(title: String, value: Boolean): CheckBox = CheckBox(context).apply {
            text = title
            isChecked = value
            root.addView(this)
        }

        val heading = { t: String ->
            root.addView(TextView(context).apply {
                text = t
                textSize = 16f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(0, (16 * dp).toInt(), 0, 0)
            })
        }

        heading("Display")
        val cbDots = check("Show dots", settings.showDots)
        val cbHeat = check("Show floor heatmap", settings.showHeatmap)
        val cbFinder = check("Show router / device finder", settings.showFinder)
        val cbExt = check("Show extender recommendation", settings.showExtender)
        slider("Dot size", 2, 20, dot, { "$it cm" }) { dot = it }
        slider("Heatmap tile size", 10, 60, cell, { "$it cm" }) { cell = it }
        slider("Heatmap opacity", 15, 90, opacity, { "$it%" }) { opacity = it }

        heading("Recording")
        slider("New dot every", 5, 50, spacing, { "$it cm" }) { spacing = it }
        val cbSpeed = check("Auto speed test every 75 cm (Speed mode)", settings.autoSpeedTest)

        heading("Colour scale")
        slider("WiFi red (weak) at", -100, -60, weak, { "$it dBm" }) { weak = it }
        slider("WiFi green (strong) at", -55, -20, strong, { "$it dBm" }) { strong = it }
        slider("Speed green at", 25, 1000, speedMax, { "$it Mbps" }) { speedMax = it }

        val scroll = ScrollView(context).apply { addView(root) }
        AlertDialog.Builder(context)
            .setTitle("Settings")
            .setView(scroll)
            .setPositiveButton("Save") { _, _ ->
                settings.dotSizeCm = dot
                settings.spacingCm = spacing
                settings.cellSizeCm = cell
                settings.heatOpacity = opacity
                settings.wifiWeak = weak
                settings.wifiStrong = strong
                settings.speedMax = speedMax
                settings.showDots = cbDots.isChecked
                settings.showHeatmap = cbHeat.isChecked
                settings.showFinder = cbFinder.isChecked
                settings.showExtender = cbExt.isChecked
                settings.autoSpeedTest = cbSpeed.isChecked
                settings.save()
                onSaved()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
