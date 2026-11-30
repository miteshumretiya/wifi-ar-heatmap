package com.example.wifiar

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.hypot

/**
 * Saves maps relative to two reference points (A and B) you tap on the floor.
 * To reload in a later session, tap the same two spots; the map is moved and rotated to fit.
 */
class MapStorage(context: Context) {

    data class SavedMap(val file: File, val name: String, val createdMs: Long, val count: Int)

    private val dir = File(context.filesDir, "maps").apply { mkdirs() }

    /** Unit vectors of the A→B frame on the floor (x/z plane). */
    private class Frame(val a: FloatArray, b: FloatArray) {
        val ux: Float
        val uz: Float
        init {
            val dx = b[0] - a[0]
            val dz = b[2] - a[2]
            val len = hypot(dx, dz).coerceAtLeast(1e-3f)
            ux = dx / len
            uz = dz / len
        }
        // Perpendicular axis.
        val wx get() = -uz
        val wz get() = ux
    }

    fun save(name: String, samples: List<Sample>, refA: FloatArray, refB: FloatArray): File {
        val f = Frame(refA, refB)
        val arr = JSONArray()
        for (s in samples) {
            val dx = s.x - refA[0]
            val dz = s.z - refA[2]
            arr.put(
                JSONObject()
                    .put("u", (dx * f.ux + dz * f.uz).toDouble())
                    .put("v", (s.y - refA[1]).toDouble())
                    .put("w", (dx * f.wx + dz * f.wz).toDouble())
                    .put("mode", s.mode.name)
                    .put("value", s.value.toDouble())
                    .put("t", s.timeMs)
                    .put("label", s.label)
                    .put("detail", s.detail)
            )
        }
        val now = System.currentTimeMillis()
        val json = JSONObject()
            .put("format", 1)
            .put("name", name)
            .put("created", now)
            .put("count", samples.size)
            .put("samples", arr)
        val file = File(dir, "map_$now.json")
        file.writeText(json.toString())
        return file
    }

    fun list(): List<SavedMap> = (dir.listFiles() ?: emptyArray())
        .filter { it.name.endsWith(".json") }
        .mapNotNull { file ->
            try {
                val j = JSONObject(file.readText())
                SavedMap(file, j.optString("name", file.name), j.optLong("created"), j.optInt("count"))
            } catch (e: Exception) {
                null
            }
        }
        .sortedByDescending { it.createdMs }

    fun load(map: SavedMap, refA: FloatArray, refB: FloatArray): List<Sample> {
        val f = Frame(refA, refB)
        val j = JSONObject(map.file.readText())
        val arr = j.getJSONArray("samples")
        val out = ArrayList<Sample>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val mode = try { Mode.valueOf(o.getString("mode")) } catch (e: Exception) { continue }
            val u = o.getDouble("u").toFloat()
            val v = o.getDouble("v").toFloat()
            val w = o.getDouble("w").toFloat()
            out.add(
                Sample(
                    x = refA[0] + u * f.ux + w * f.wx,
                    y = refA[1] + v,
                    z = refA[2] + u * f.uz + w * f.wz,
                    mode = mode,
                    value = o.getDouble("value").toFloat(),
                    timeMs = o.optLong("t"),
                    label = o.optString("label"),
                    detail = o.optString("detail"),
                )
            )
        }
        return out
    }

    fun delete(map: SavedMap) {
        map.file.delete()
    }
}
