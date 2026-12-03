package com.rusty.museecho.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The automatic check's short-window outcome cache (round-12
 * lightweighting, see [UpdateCheckWindow]): inside the window the
 * last definitive outcome is served without a request; outside it
 * — or when the cache can't decide — the check must run.
 */
class UpdateCheckWindowTest {
    private val now = 1_700_000_000_000L
    private val within = now - UpdateCheckWindow.WINDOW_MS / 2
    private val beyond = now - UpdateCheckWindow.WINDOW_MS

    @Test
    fun freshUpToDateOutcomeIsServed() {
        val entry = UpdateETagCache.Entry("20261201-0000", null)
        val out = UpdateCheckWindow.freshOutcome(entry, "20261202-0000", within, now)
        assertEquals(GithubCheck.UpToDate("20261201-0000"), out)
    }

    @Test
    fun freshAvailableOutcomeIsServed() {
        val entry = UpdateETagCache.Entry("20261203-0000", "https://example.invalid/a.apk")
        val out = UpdateCheckWindow.freshOutcome(entry, "20261202-0000", within, now)
        assertEquals(
            GithubCheck.Available(GithubRelease("20261203-0000", "https://example.invalid/a.apk")),
            out,
        )
    }

    @Test
    fun staleOutcomeIsNotServed() {
        val entry = UpdateETagCache.Entry("20261201-0000", null)
        assertNull(UpdateCheckWindow.freshOutcome(entry, "20261202-0000", beyond, now))
        assertNull(UpdateCheckWindow.freshOutcome(entry, "20261202-0000", 0L, now))
    }

    @Test
    fun undecidableCacheIsNotServed() {
        // A newer cached tag whose URL was never stored: the window
        // must not invent an answer — the check runs (and refetches).
        val entry = UpdateETagCache.Entry("20261203-0000", null)
        assertNull(UpdateCheckWindow.freshOutcome(entry, "20261202-0000", within, now))
        assertNull(UpdateCheckWindow.freshOutcome(null, "20261202-0000", within, now))
    }
}
