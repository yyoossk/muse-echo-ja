package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The adaptive :stt idle exit (round-9 lightweighting, see [SttIdleExit]). */
class SttIdleExitTest {
    private val minute = 60_000L

    @Test
    fun noHistoryKeepsTheFixedBound() {
        assertEquals(SttIdleExit.IDLE_EXIT_MS, SttIdleExit.adaptiveIdleMs(emptyList()))
        assertEquals(10 * minute, SttIdleExit.adaptiveIdleMs(emptyList()))
    }

    @Test
    fun smallMedianGapStaysNearTheCeiling() {
        // Requests every ~2 minutes: the bound is 20 − 2 = 18 min.
        assertEquals(18 * minute, SttIdleExit.adaptiveIdleMs(listOf(2 * minute, 2 * minute, 3 * minute)))
        // A zero gap (back-to-back work) reaches the ceiling.
        assertEquals(SttIdleExit.MAX_IDLE_MS, SttIdleExit.adaptiveIdleMs(listOf(0L)))
    }

    @Test
    fun hugeMedianGapHitsTheFloor() {
        assertEquals(SttIdleExit.MIN_IDLE_MS, SttIdleExit.adaptiveIdleMs(listOf(2 * 60 * minute)))
        assertEquals(3 * minute, SttIdleExit.adaptiveIdleMs(listOf(60 * minute, 30 * minute)))
    }

    @Test
    fun medianIsTheMiddleGap() {
        // Sorted gaps 1, 5, 9 min → median 5 → 20 − 5 = 15 min.
        assertEquals(15 * minute, SttIdleExit.adaptiveIdleMs(listOf(9 * minute, 1 * minute, 5 * minute)))
        // Even count: the mean of the two middle gaps (2, 4 → 3).
        assertEquals(17 * minute, SttIdleExit.adaptiveIdleMs(listOf(2 * minute, 4 * minute)))
    }

    @Test
    fun shouldExitHonoursAPassedIdleMs() {
        val t0 = 1_000_000L
        assertFalse(SttIdleExit.shouldExit(t0, t0 + 5 * minute, recognizerResident = false, streamsOpen = false, idleMs = 10 * minute))
        assertTrue(SttIdleExit.shouldExit(t0, t0 + 5 * minute, recognizerResident = false, streamsOpen = false, idleMs = 3 * minute))
        // The other conditions still gate, whatever the bound.
        assertFalse(SttIdleExit.shouldExit(t0, t0 + 60 * minute, recognizerResident = true, streamsOpen = false, idleMs = 3 * minute))
        assertFalse(SttIdleExit.shouldExit(t0, t0 + 60 * minute, recognizerResident = false, streamsOpen = true, idleMs = 3 * minute))
        assertFalse(SttIdleExit.shouldExit(0L, t0 + 60 * minute, recognizerResident = false, streamsOpen = false, idleMs = 3 * minute))
    }
}
