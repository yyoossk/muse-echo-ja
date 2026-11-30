package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadResumeTest {
    @Test
    fun rangeHeaderOnlyForAPartial() {
        assertNull(DownloadResume.rangeHeader(0))
        assertNull(DownloadResume.rangeHeader(-1))
        assertEquals("bytes=12345-", DownloadResume.rangeHeader(12345))
    }

    @Test
    fun only206Appends() {
        assertTrue(DownloadResume.appends(206))
        assertFalse(DownloadResume.appends(200))
        assertFalse(DownloadResume.appends(404))
        assertFalse(DownloadResume.appends(416))
    }

    @Test
    fun totalCountsTheKeptBytesOnlyWhenAppending() {
        assertEquals(1_500L, DownloadResume.totalBytes(500, 1_000, append = true))
        assertEquals(500L, DownloadResume.totalBytes(500, 1_000, append = false))
    }

    @Test
    fun resumableNeedsAPartialShortOfTheExpectedSize() {
        assertTrue(DownloadResume.resumable(100, 200))
        assertTrue(DownloadResume.resumable(100, 0)) // total unknown
        assertFalse(DownloadResume.resumable(0, 200))
        assertFalse(DownloadResume.resumable(200, 200)) // already complete
        assertFalse(DownloadResume.resumable(300, 200)) // oversized: start over
    }

    @Test
    fun partSizesMatchTheHostedTtsPack() {
        // The real pack: 158,427,654 bytes in 4 parts split at 45 MiB.
        val total = 158_427_654L
        val part = 47_185_920L
        assertEquals(part, DownloadResume.partSize(total, 4, part, 0))
        assertEquals(part, DownloadResume.partSize(total, 4, part, 1))
        assertEquals(part, DownloadResume.partSize(total, 4, part, 2))
        assertEquals(16_869_894L, DownloadResume.partSize(total, 4, part, 3))
        assertEquals(total, (0..3).sumOf { DownloadResume.partSize(total, 4, part, it) })
    }
}
