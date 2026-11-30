package com.rusty.museecho.gadget

/**
 * A bounded in-memory cache of built-in-voice synthesis results: the raw
 * sample chunks for one sentence at one speed. Replies repeat themselves
 * (timer announcements, weather, the test sentence), and MeloTTS synthesis
 * is the slow part on the Echo's CPU, so a repeated sentence plays from
 * here instead of being generated again.
 *
 * Eviction is least-recently-used, bounded both by entry count and by
 * total samples. Gain is applied at playback, not synthesis, so it is
 * not part of the key; the reading dictionary is applied to the text
 * before sentence splitting, so it is not part of the key either.
 */
class SynthCache(
    private val maxSamples: Int = 4_000_000,
    private val maxEntries: Int = 64,
) {
    data class Entry(val chunks: List<FloatArray>, val sampleRate: Int) {
        val samples: Int get() = chunks.sumOf { it.size }
    }

    // accessOrder = true: iteration order is least-recently-used first.
    private val map = LinkedHashMap<String, Entry>(16, 0.75f, true)
    private var totalSamples = 0

    @Synchronized
    fun get(text: String, speed: Float): Entry? = map[key(text, speed)]

    @Synchronized
    fun put(text: String, speed: Float, entry: Entry) {
        if (entry.samples > maxSamples) return // one huge sentence: never cached
        val k = key(text, speed)
        map.remove(k)?.let { totalSamples -= it.samples }
        map[k] = entry
        totalSamples += entry.samples
        while (map.isNotEmpty() && (totalSamples > maxSamples || map.size > maxEntries)) {
            val eldest = map.entries.first()
            totalSamples -= eldest.value.samples
            map.remove(eldest.key)
        }
    }

    @Synchronized
    fun size(): Int = map.size

    @Synchronized
    fun clear() {
        map.clear()
        totalSamples = 0
    }

    companion object {
        fun key(text: String, speed: Float): String = "${(speed * 100).toInt()}|$text"
    }
}
