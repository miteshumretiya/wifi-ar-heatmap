package com.example.wifiar

/** One measurement: where in the room (metres, AR world space) and how strong the signal was. */
data class Sample(
    val x: Float,
    val y: Float,
    val z: Float,
    val rssi: Int,
    val timeMs: Long,
)

/** Thread-safe list of samples, shared by the UI thread and the GL render thread. */
class SampleStore(private val maxSamples: Int = 20_000) {

    private val samples = ArrayList<Sample>()

    /** Increments on every change so the renderer knows when to rebuild its buffers. */
    @Volatile
    var version: Int = 0
        private set

    @Synchronized
    fun add(sample: Sample) {
        if (samples.size >= maxSamples) samples.removeAt(0)
        samples.add(sample)
        version++
    }

    @Synchronized
    fun clear() {
        samples.clear()
        version++
    }

    @Synchronized
    fun size(): Int = samples.size

    @Synchronized
    fun copy(): List<Sample> = ArrayList(samples)
}
