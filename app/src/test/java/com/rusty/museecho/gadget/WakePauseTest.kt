package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WakePauseTest {
    private val now = 1_700_000_000_000L

    @Test
    fun deadlineIsNowPlusMinutes() {
        assertEquals(now + 30 * 60_000L, WakePause.untilFrom(now, 30))
        assertEquals(now + 120 * 60_000L, WakePause.untilFrom(now, 120))
    }

    @Test
    fun nonPositiveMinutesMeanNoPause() {
        assertEquals(0L, WakePause.untilFrom(now, 0))
        assertEquals(0L, WakePause.untilFrom(now, -5))
        assertFalse(WakePause.isActive(0L, now))
    }

    @Test
    fun activeOnlyWhileDeadlineIsInTheFuture() {
        val until = WakePause.untilFrom(now, 30)
        assertTrue(WakePause.isActive(until, now))
        assertTrue(WakePause.isActive(until, until - 1))
        assertFalse(WakePause.isActive(until, until))
        assertFalse(WakePause.isActive(until, until + 1))
    }

    @Test
    fun remainingMinutesRoundUp() {
        val until = WakePause.untilFrom(now, 30)
        assertEquals(30, WakePause.remainingMinutes(until, now))
        assertEquals(29, WakePause.remainingMinutes(until, now + 60_000L))
        // 59 seconds left still reads as a minute, so the pause never looks over early.
        assertEquals(1, WakePause.remainingMinutes(until, until - 59_000L))
        assertEquals(0, WakePause.remainingMinutes(until, until))
        assertEquals("あと約30分", WakePause.remainingText(until, now))
        assertEquals("", WakePause.remainingText(until, until))
    }
}
