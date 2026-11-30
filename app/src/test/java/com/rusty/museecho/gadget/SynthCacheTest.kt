package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SynthCacheTest {
    private fun entry(samples: Int) = SynthCache.Entry(listOf(FloatArray(samples)), 44_100)

    @Test
    fun storesAndReturnsByTextAndSpeed() {
        val cache = SynthCache()
        cache.put("こんにちは。", 1.0f, entry(100))
        assertNotNull(cache.get("こんにちは。", 1.0f))
        assertNull(cache.get("こんにちは。", 1.25f)) // another speed is another synthesis
        assertNull(cache.get("さようなら。", 1.0f))
    }

    @Test
    fun evictsLeastRecentlyUsedWhenOverSampleBudget() {
        val cache = SynthCache(maxSamples = 250, maxEntries = 64)
        cache.put("a", 1.0f, entry(100))
        cache.put("b", 1.0f, entry(100))
        cache.get("a", 1.0f) // a is now most-recently used
        cache.put("c", 1.0f, entry(100)) // 300 > 250: b (the LRU) goes
        assertNotNull(cache.get("a", 1.0f))
        assertNull(cache.get("b", 1.0f))
        assertNotNull(cache.get("c", 1.0f))
        assertEquals(2, cache.size())
    }

    @Test
    fun evictsWhenOverEntryBudget() {
        val cache = SynthCache(maxSamples = 1_000_000, maxEntries = 2)
        cache.put("a", 1.0f, entry(10))
        cache.put("b", 1.0f, entry(10))
        cache.put("c", 1.0f, entry(10))
        assertEquals(2, cache.size())
        assertNull(cache.get("a", 1.0f))
    }

    @Test
    fun oversizeEntryIsNeverStored() {
        val cache = SynthCache(maxSamples = 50)
        cache.put("big", 1.0f, entry(100))
        assertEquals(0, cache.size())
        assertNull(cache.get("big", 1.0f))
    }

    @Test
    fun replacingSameKeyDoesNotDoubleCount() {
        val cache = SynthCache(maxSamples = 150)
        cache.put("a", 1.0f, entry(100))
        cache.put("a", 1.0f, entry(100))
        cache.put("b", 1.0f, entry(40)) // total is 140, not 240: nothing evicted
        assertEquals(2, cache.size())
    }
}
