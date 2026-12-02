package com.rusty.museecho.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The conditional update check (round-3 lightweighting): a 304 is
 * decided from the cached entry — up to date, the same update still
 * available, or "ask again" when the cache can't know.
 */
class UpdateETagCacheTest {
    @Test
    fun noCacheMeansRefetch() {
        assertTrue(UpdateETagCache.outcomeFor(null, "20261201-0000") is UpdateETagCache.Decision.Refetch)
    }

    @Test
    fun cachedOlderOrSameTagIsUpToDate() {
        val older = UpdateETagCache.Entry("20261201-0000", "https://example.invalid/a.apk")
        val d = UpdateETagCache.outcomeFor(older, "20261202-0000")
        assertEquals(UpdateETagCache.Decision.UpToDate("20261201-0000"), d)
        val same = UpdateETagCache.Entry("20261202-0000", null)
        assertEquals(
            UpdateETagCache.Decision.UpToDate("20261202-0000"),
            UpdateETagCache.outcomeFor(same, "20261202-0000"),
        )
    }

    @Test
    fun cachedNewerTagWithUrlIsAvailable() {
        val entry = UpdateETagCache.Entry("20261203-0000", "https://example.invalid/a.apk")
        val d = UpdateETagCache.outcomeFor(entry, "20261202-0000")
        assertEquals(
            UpdateETagCache.Decision.Available(GithubRelease("20261203-0000", "https://example.invalid/a.apk")),
            d,
        )
    }

    @Test
    fun cachedNewerTagWithoutUrlRefetches() {
        // The tag was cached from an "up to date" answer (no URL was
        // stored); a build older than it can't be offered the update
        // from the cache alone.
        val entry = UpdateETagCache.Entry("20261203-0000", null)
        assertTrue(UpdateETagCache.outcomeFor(entry, "20261202-0000") is UpdateETagCache.Decision.Refetch)
    }
}
