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

    // -- Round-7: sub-caps (images vs other; the total is unchanged) ----

    @Test
    fun subCapsSumToTheTotalCap() {
        assertEquals(CacheCap.CAP_BYTES, CacheCap.IMAGE_CAP_BYTES + CacheCap.OTHER_CAP_BYTES)
    }

    @Test
    fun categoriesFollowTheSlideCopiesFolder() {
        assertEquals(CacheCap.Category.IMAGE, CacheCap.categoryOf("/cache/slide-copies/abc.jpg"))
        assertEquals(CacheCap.Category.OTHER, CacheCap.categoryOf("/cache/stt-1.pcm"))
        assertEquals(CacheCap.Category.OTHER, CacheCap.categoryOf("/cache/http-cache/journal"))
    }

    @Test
    fun imagesOverTheirSubCapAreEvictedEvenUnderTheTotal() {
        // 60 MB of copies over a 50 MB image sub-cap, total far
        // under the total cap: the oldest copy still goes.
        val entries = listOf(
            old("/cache/slide-copies/new.jpg", 30, 2 * 3_600_000L),
            old("/cache/slide-copies/old.jpg", 30, 9 * 3_600_000L),
            old("/cache/staging.bin", 10, 9 * 3_600_000L),
        )
        val out = CacheCap.evictions(
            entries, now,
            capBytes = 512L * 1024 * 1024,
            imageCapBytes = 50L * 1024 * 1024,
            otherCapBytes = 462L * 1024 * 1024,
        )
        assertEquals(listOf("/cache/slide-copies/old.jpg"), out)
    }

    @Test
    fun otherOverItsSubCapShedsOldestFirst() {
        val entries = listOf(
            old("/cache/part-a.bin", 40, 9 * 3_600_000L),
            old("/cache/part-b.bin", 40, 5 * 3_600_000L),
            old("/cache/slide-copies/pic.jpg", 10, 9 * 3_600_000L),
        )
        // 80 MB of other over a 50 MB sub-cap: one 40 MB part goes,
        // the image (inside its own sub-cap) is untouched.
        val out = CacheCap.evictions(
            entries, now,
            capBytes = 512L * 1024 * 1024,
            imageCapBytes = 462L * 1024 * 1024,
            otherCapBytes = 50L * 1024 * 1024,
        )
        assertEquals(listOf("/cache/part-a.bin"), out)
    }
}
