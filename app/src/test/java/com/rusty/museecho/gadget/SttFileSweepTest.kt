package com.rusty.museecho.gadget

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The stale staging-file sweep (round 4). */
class SttFileSweepTest {
    private val now = 1_700_000_000_000L

    @Test
    fun onlyStagingNamesMatch() {
        assertTrue(SttFileSweep.isStagingName("stt-note-3.pcm"))
        assertTrue(SttFileSweep.isStagingName("stt-note-3-2.pcm"))
        assertFalse(SttFileSweep.isStagingName("stt-note-3.wav"))
        assertFalse(SttFileSweep.isStagingName("github-update.apk"))
        assertFalse(SttFileSweep.isStagingName("other.pcm"))
    }

    @Test
    fun stalenessNeedsTheFullAge() {
        assertFalse(SttFileSweep.isStale(now - 60_000L, now))
        assertTrue(SttFileSweep.isStale(now - SttFileSweep.STALE_MS, now))
        assertTrue(SttFileSweep.isStale(now - SttFileSweep.STALE_MS - 1, now))
        // An unreadable stamp is never swept.
        assertFalse(SttFileSweep.isStale(0L, now))
    }
}
