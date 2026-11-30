package com.example.wifiar

/** Thread-safe list of samples for all modes, shared by UI, analysis and render threads. */
class SampleStore(private val maxSamples: Int = 60_000) {

    private val samples = ArrayList<Sample>()

    /** Increments on every change. */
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
    fun addAll(list: List<Sample>) {
        samples.addAll(list)
        while (samples.size > maxSamples) samples.removeAt(0)
        version++
    }

    /** Clears one mode, or everything when [mode] is null. */
    @Synchronized
    fun clear(mode: Mode? = null) {
        if (mode == null) samples.clear() else samples.removeAll { it.mode == mode }
        version++
    }

    @Synchronized
    fun count(mode: Mode): Int = samples.count { it.mode == mode }

    @Synchronized
    fun copy(mode: Mode): List<Sample> = samples.filter { it.mode == mode }

    @Synchronized
    fun copyAll(): List<Sample> = ArrayList(samples)

    @Synchronized
    fun modesPresent(): Set<Mode> = samples.mapTo(LinkedHashSet()) { it.mode }
}
