package com.example.wifiar

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.util.Locale

/** CSV export, sharing files and saving videos to the gallery. */
object FileExports {

    fun writeCsv(context: Context, samples: List<Sample>): File {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, "wifi_ar_heatmap_${System.currentTimeMillis()}.csv")
        file.bufferedWriter().use { w ->
            // x/y/z are metres from where the app started; y is up.
            w.write("time_ms,mode,x_m,y_m,z_m,value,unit,label,detail\n")
            for (s in samples) {
                w.write(
                    String.format(
                        Locale.US, "%d,%s,%.3f,%.3f,%.3f,%.2f,%s,%s,%s\n",
                        s.timeMs, s.mode.name, s.x, s.y, s.z, s.value, s.mode.unit, csv(s.label), csv(s.detail),
                    )
                )
            }
        }
        return file
    }

    private fun csv(s: String): String = "\"" + s.replace("\"", "\"\"") + "\""

    fun share(context: Context, file: File, mime: String, title: String) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, title))
    }

    /** Copies a video into the phone's gallery (Movies/WiFi AR Heatmap). Returns true on success. */
    fun saveVideoToGallery(context: Context, file: File): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        return try {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, file.name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/WiFi AR Heatmap")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return false
            resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } } ?: return false
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            file.delete()
            true
        } catch (e: Exception) {
            false
        }
    }
}
