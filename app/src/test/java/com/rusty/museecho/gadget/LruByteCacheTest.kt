package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The decoded-image cache's eviction policy (round-3
 * lightweighting): least-recently-used entries go first, a value
 * bigger than the whole cache is never held, evictHalf sheds the
 * cold half, and the trim-stage mapping releases images before
 * everything.
 */
class LruByteCacheTest {
    private fun cache(cap: Long) = LruByteCache<String, ByteArray>(cap) { it.size.toLong() }

    @Test
    fun evictsLeastRecentlyUsedFirst() {
        val c = cache(10)
        c.put("a", ByteArray(4))
        c.put("b", ByteArray(4))
        c.get("a") // a is now warmer than b
        c.put("c", ByteArray(4)) // 12 > 10: b (coldest) goes
        assertNull(c["b"])
        assertEquals(4, c["a"]!!.size)
        assertEquals(4, c["c"]!!.size)
        assertEquals(8L, c.bytes)
    }

    @Test
    fun oversizeValueIsNotCached() {
        val c = cache(10)
        c.put("big", ByteArray(11))
        assertNull(c["big"])
        assertEquals(0L, c.bytes)
    }

    @Test
    fun replacingAKeyCountsOnce() {
        val c = cache(10)
        c.put("a", ByteArray(6))
        c.put("a", ByteArray(3))
        assertEquals(3L, c.bytes)
        assertEquals(1, c.size)
    }

    @Test
    fun evictHalfShedsTheColdHalf() {
        val c = cache(100)
        c.put("a", ByteArray(25))
        c.put("b", ByteArray(25))
        c.put("c", ByteArray(25))
        c.put("d", ByteArray(25))
        c.evictHalf()
        assertEquals(50L, c.bytes)
        assertNull(c["a"])
        assertNull(c["b"])
    }

    @Test
    fun countCapEvictsLruDespiteByteRoom() {
        // Round-9: a cache with byte room to spare still sheds its
        // least-recently-used entries past the entry-count cap.
        val c = LruByteCache<String, ByteArray>(1_000_000, maxEntries = 3) { it.size.toLong() }
        c.put("a", ByteArray(4))
        c.put("b", ByteArray(4))
        c.put("c", ByteArray(4))
        c.get("a") // a is warmer than b and c
        c.put("d", ByteArray(4)) // 4 entries > cap 3: b (coldest) goes
        assertEquals(3, c.size)
        assertNull(c["b"])
        assertEquals(4, c["a"]!!.size)
        assertEquals(4, c["d"]!!.size)
    }

    @Test
    fun defaultCountCapIsUnbounded() {
        val c = cache(1_000_000)
        repeat(600) { c.put("k$it", ByteArray(4)) }
        assertEquals(600, c.size)
    }

    @Test
    fun clearEmpties() {
        val c = cache(100)
        c.put("a", ByteArray(10))
        c.clear()
        assertEquals(0L, c.bytes)
        assertNull(c["a"])
    }

    @Test
    fun evictIfDropsOnlyMatchesAndKeepsTheBooks() {
        // The screen-generation release (round-6 lightweighting):
        // entries stamped with an older generation go, the current
        // screen's stay, and the byte count follows.
        val c = LruByteCache<String, Pair<Int, ByteArray>>(100) { it.second.size.toLong() }
        c.put("old1", 1 to ByteArray(30))
        c.put("old2", 1 to ByteArray(30))
        c.put("new", 2 to ByteArray(30))
        val removed = c.evictIf { _, v -> v.first < 2 }
        assertEquals(2, removed)
        assertEquals(30L, c.bytes)
        assertNull(c["old1"])
        assertNull(c["old2"])
        assertEquals(30, c["new"]!!.second.size)
        assertEquals(0, c.evictIf { _, _ -> false })
    }

    @Test
    fun trimStagesReleaseImagesFirst() {
        assertEquals(MemoryStages.STAGE_NONE, MemoryStages.stageFor(MemoryStages.TRIM_RUNNING_LOW))
        assertEquals(MemoryStages.STAGE_IMAGES, MemoryStages.stageFor(MemoryStages.TRIM_UI_HIDDEN))
        assertEquals(MemoryStages.STAGE_IMAGES, MemoryStages.stageFor(MemoryStages.TRIM_BACKGROUND))
        assertEquals(MemoryStages.STAGE_ALL, MemoryStages.stageFor(MemoryStages.TRIM_RUNNING_CRITICAL))
        assertEquals(MemoryStages.STAGE_ALL, MemoryStages.stageFor(MemoryStages.TRIM_MODERATE))
        assertEquals(MemoryStages.STAGE_DEEP, MemoryStages.stageFor(MemoryStages.TRIM_COMPLETE))
    }
}
