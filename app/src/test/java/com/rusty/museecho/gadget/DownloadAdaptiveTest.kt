package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The download's adaptive parallelism (round-6 lightweighting):
 * the connection target steps with the measured per-connection
 * throughput within its clamps, and a sidecar state written for
 * the old 4-segment plan converts exactly to the 8-segment plan,
 * so an interrupted older download resumes instead of restarting
 * (or being mistaken for complete).
 */
class DownloadAdaptiveTest {

    @Test
    fun targetStepsUpWhenEachConnectionIsFast() {
        assertEquals(3, DownloadSegments.adaptiveTarget(2, 600.0 * 1024, 8))
        assertEquals(8, DownloadSegments.adaptiveTarget(8, 600.0 * 1024, 8)) // capped at the plan
    }

    @Test
    fun targetStepsDownWhenConnectionsStarve() {
        assertEquals(1, DownloadSegments.adaptiveTarget(2, 10.0 * 1024, 8))
        assertEquals(1, DownloadSegments.adaptiveTarget(1, 10.0 * 1024, 8)) // never below one
    }

    @Test
    fun targetHoldsInBetween() {
        assertEquals(3, DownloadSegments.adaptiveTarget(3, 200.0 * 1024, 8))
        assertEquals(2, DownloadSegments.adaptiveTarget(2, DownloadSegments.FAST_PER_CONNECTION_BPS - 1, 8))
        assertEquals(3, DownloadSegments.adaptiveTarget(2, DownloadSegments.FAST_PER_CONNECTION_BPS, 8))
        assertEquals(2, DownloadSegments.adaptiveTarget(2, DownloadSegments.SLOW_PER_CONNECTION_BPS, 8))
    }

    @Test
    fun remapFromFourSegmentsToEight() {
        val total = 1000L
        // Old plan: 4 × 250. Done: seg0 full, seg1 100 in, seg2 empty, seg3 full.
        val oldDone = longArrayOf(250, 100, 0, 250)
        val remapped = DownloadSegments.remapDone(total, 4, oldDone, 8)!!
        // New plan: 8 × 125, judged by the contiguously covered prefix of each.
        assertEquals(listOf(125L, 125L, 100L, 0L, 0L, 0L, 125L, 125L), remapped.toList())
        // Nothing the old state claimed is lost or invented.
        val newSegments = DownloadSegments.plan(total, 8)
        assertEquals(600L, DownloadSegments.totalDone(newSegments, remapped))
    }

    @Test
    fun remapIdentityAndBadInput() {
        val done = longArrayOf(10, 0, 30, 5)
        val same = DownloadSegments.remapDone(400, 4, done, 4)!!
        assertEquals(done.toList(), same.toList())
        assertNull(DownloadSegments.remapDone(400, 4, longArrayOf(1, 2), 8))
        assertNull(DownloadSegments.remapDone(0, 4, done, 8))
    }

    @Test
    fun remappedStateParsesAgainstTheNewPlan() {
        val total = 1000L
        val oldDone = longArrayOf(100, 0, 50, 100)
        val remapped = DownloadSegments.remapDone(total, 4, oldDone, DownloadSegments.SEGMENT_COUNT)!!
        val segments = DownloadSegments.plan(total)
        val parsed = DownloadSegments.decodeState(DownloadSegments.encodeState(remapped), segments)
        assertEquals(remapped.toList(), parsed!!.toList())
    }
}
