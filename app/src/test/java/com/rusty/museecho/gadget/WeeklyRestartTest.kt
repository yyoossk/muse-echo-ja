package com.rusty.museecho.gadget

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The weekly auto-restart due-check (batch 3 item 6). */
class WeeklyRestartTest {

    private val day = 24 * 60 * 60_000L
    private val now = 1_700_000_000_000L

    @Test
    fun offIsNeverDue() {
        assertFalse(WeeklyRestart.isDue(enabled = false, lastMs = now - 30 * day, nowMs = now, quietNow = true))
    }

    @Test
    fun noBaselineIsNotDue() {
        // The option was just switched on: the week starts from the first
        // watchdog tick instead of restarting on the spot.
        assertFalse(WeeklyRestart.isDue(enabled = true, lastMs = 0L, nowMs = now, quietNow = true))
    }

    @Test
    fun aWeekMustPass() {
        assertFalse(WeeklyRestart.isDue(enabled = true, lastMs = now - 6 * day, nowMs = now, quietNow = true))
        assertTrue(WeeklyRestart.isDue(enabled = true, lastMs = now - 7 * day, nowMs = now, quietNow = true))
        assertTrue(WeeklyRestart.isDue(enabled = true, lastMs = now - 21 * day, nowMs = now, quietNow = true))
    }

    @Test
    fun onlyDuringQuietHours() {
        assertFalse(WeeklyRestart.isDue(enabled = true, lastMs = now - 7 * day, nowMs = now, quietNow = false))
    }
}
