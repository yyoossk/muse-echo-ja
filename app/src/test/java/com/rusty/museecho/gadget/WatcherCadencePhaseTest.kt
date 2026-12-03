package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The shared schedule grid (round-10 lightweighting): watchers
 * with the same cadence land on the same wall-clock boundaries,
 * whatever their private start phases were; the delay is always
 * in (0, cadence], and quiet hours keep the plain re-check delay.
 */
class WatcherCadencePhaseTest {

    @Test
    fun delayRunsToTheNextGridBoundary() {
        val cadence = 240_000L // the desktop/laptop cadence
        assertEquals(cadence, WatcherCadence.alignedDelay(0L, cadence))
        assertEquals(cadence - 1L, WatcherCadence.alignedDelay(1L, cadence))
        assertEquals(1L, WatcherCadence.alignedDelay(cadence - 1L, cadence))
        assertEquals(cadence, WatcherCadence.alignedDelay(cadence, cadence))
        assertEquals(cadence - 90_000L, WatcherCadence.alignedDelay(cadence + 90_000L, cadence))
    }

    @Test
    fun sameCadenceAlignsFromDifferentPhases() {
        val cadence = WatcherCadence.DESKTOP_MS
        assertEquals(WatcherCadence.LAPTOP_MS, cadence) // the two 4-minute watchers share a grid
        val startA = 1_700_000_123_456L
        // 20 s later is still inside the same grid slot (36,544 ms
        // remain in it), so both starts share the next boundary.
        val startB = startA + 20_000L
        val landA = startA + WatcherCadence.alignedDelay(startA, cadence)
        val landB = startB + WatcherCadence.alignedDelay(startB, cadence)
        // Both land on grid boundaries; B started later in the same
        // slot, so they land on the SAME boundary and wake together.
        assertEquals(0L, landA % cadence)
        assertEquals(landA, landB)
    }

    @Test
    fun delayIsNeverZeroOrNegative() {
        val cadence = WatcherCadence.PRESENCE_MS
        var t = 0L
        while (t < 10 * cadence) {
            val d = WatcherCadence.alignedDelay(t, cadence)
            assertTrue(d in 1..cadence)
            t += 9_973L
        }
        assertEquals(0L, WatcherCadence.alignedDelay(123L, 0L))
    }

    @Test
    fun quietHoursKeepTheRecheckDelay() {
        val now = 1_700_000_123_456L
        assertEquals(
            WatcherCadence.QUIET_POLL_MS,
            WatcherCadence.alignedDelayFor(quiet = true, nowMs = now, normalMs = WatcherCadence.LAPTOP_MS),
        )
        assertEquals(
            WatcherCadence.alignedDelay(now, WatcherCadence.LAPTOP_MS),
            WatcherCadence.alignedDelayFor(quiet = false, nowMs = now, normalMs = WatcherCadence.LAPTOP_MS),
        )
    }

    @Test
    fun presenceStaysOneMinute() {
        assertEquals(60_000L, WatcherCadence.PRESENCE_MS)
    }
}
