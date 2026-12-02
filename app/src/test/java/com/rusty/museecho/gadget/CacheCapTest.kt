package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Round-5: the app cache's overall size cap (see CacheCap). */
class CacheCapTest {
    private val now = 10L * 60 * 60_000L // 10 h in: ages below are relative to this
    private fun old(path: String, mb: Long, ageMs: Long) =
        CacheCap.Entry(path, mb * 1024 * 1024, now - ageMs)

    @Test
    fun underCapEvictsNothing() {
        val entries = listOf(old("a", 10, 5 * 3_600_000L), old("b", 10, 5 * 3_600_000L))
        assertEquals(emptyList<String>(), CacheCap.evictions(entries, now, capBytes = 100L * 1024 * 1024))
    }

    @Test
    fun overCapEvictsOldestFirstUntilItFits() {
        val entries = listOf(
            old("newest", 40, 2 * 3_600_000L),
            old("oldest", 40, 9 * 3_600_000L),
            old("middle", 40, 5 * 3_600_000L),
        )
        // 120 MB over a 100 MB cap: only the oldest has to go.
        assertEquals(listOf("oldest"), CacheCap.evictions(entries, now, capBytes = 100L * 1024 * 1024))
    }

    @Test
    fun youngFilesAreNeverEvicted() {
        val entries = listOf(
            old("young-huge", 500, 5 * 60_000L), // 5 minutes old: untouchable
            old("old", 40, 9 * 3_600_000L),
        )
        val out = CacheCap.evictions(entries, now, capBytes = 100L * 1024 * 1024)
        assertEquals(listOf("old"), out)
    }

    @Test
    fun emptyCacheEvictsNothing() {
        assertTrue(CacheCap.evictions(emptyList(), now).isEmpty())
    }
}
