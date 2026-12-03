package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Round-13 lightweighting: the pure policies behind the two items. */
class Round13HelpersTest {

    // -- Item 2: recogniser pre-warm at recording start ----------------
    // The pre-warm itself is IPC: GadgetService.startTalking asks
    // preloadSenseVoice when the note is headed for on-device
    // transcription (the same trimLive flag the recorder start
    // takes). Its await-the-in-flight-load property is the :stt
    // process's single decode thread plus the engine's synchronised
    // recogniser build — neither is unit-testable here, so this
    // item deliberately adds no policy test.

    // -- Item 3: full tick suspension ----------------------------------

    @Test
    fun tickDoesNotSuspendWhileScreenOnOrRinging() {
        assertNull(TimerTickPolicy.suspendMs(screenOff = false, nearestDueInMs = 3_600_000, ringing = false))
        assertNull(TimerTickPolicy.suspendMs(screenOff = false, nearestDueInMs = null, ringing = false))
        assertNull(TimerTickPolicy.suspendMs(screenOff = true, nearestDueInMs = 3_600_000, ringing = true))
        assertNull(TimerTickPolicy.suspendMs(screenOff = true, nearestDueInMs = null, ringing = true))
    }

    @Test
    fun tickDoesNotSuspendInsideTheFineWindow() {
        assertNull(TimerTickPolicy.suspendMs(true, TimerTickPolicy.FINE_WINDOW_MS, false))
        assertNull(TimerTickPolicy.suspendMs(true, 10_000, false))
        assertNull(TimerTickPolicy.suspendMs(true, 0, false))
        assertNull(TimerTickPolicy.suspendMs(true, -5_000, false)) // overdue: fire now, on the fine tick
    }

    @Test
    fun tickSuspendsUntilTheFineWindowOpens() {
        assertEquals(1L, TimerTickPolicy.suspendMs(true, TimerTickPolicy.FINE_WINDOW_MS + 1, false))
        assertEquals(5_000L, TimerTickPolicy.suspendMs(true, 20_000, false))
        assertEquals(
            3_600_000L - TimerTickPolicy.FINE_WINDOW_MS,
            TimerTickPolicy.suspendMs(true, 3_600_000, false),
        )
    }

    @Test
    fun tickSuspendsIndefinitelyWithNoDeadline() {
        assertEquals(
            TimerTickPolicy.SUSPEND_INDEFINITE_MS,
            TimerTickPolicy.suspendMs(true, null, false),
        )
    }

    @Test
    fun suspensionNeverCrossesIntoTheFineWindow() {
        // The exactness property: a finite suspension plus the fine
        // window never exceeds the time to the deadline, so the loop
        // is back on the 1-second tick before the countdown-voice
        // window and the ring moment — the ring lands exactly as
        // it did on the round-8 coarsened sleep.
        for (due in listOf(15_001L, 16_000L, 29_999L, 30_000L, 30_001L, 60_000L, 90_000L, 3_600_000L, 86_400_000L)) {
            val s = TimerTickPolicy.suspendMs(true, due, false)
            assertTrue("due=$due suspend=$s", s != null && s > 0 && s + TimerTickPolicy.FINE_WINDOW_MS <= due)
        }
    }

    @Test
    fun tickWakeEpochAdvancesOnBump() {
        val before = TickWake.epoch.value
        TickWake.bump()
        assertEquals(before + 1, TickWake.epoch.value)
    }
}
