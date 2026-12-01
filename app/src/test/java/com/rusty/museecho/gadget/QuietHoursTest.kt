package com.rusty.museecho.gadget

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalTime

class QuietHoursTest {

    @Test
    fun quietHoursAreOffByDefault() {
        // The user never asked for a nightly mode: unless they turn quiet
        // hours on themselves, the wake word must keep listening at night.
        assertFalse(QuietHours.DEFAULT_ENABLED)
    }

    @Test
    fun windowStillWrapsMidnightWhenEnabled() {
        // The window behaviour itself is unchanged for users who opt in.
        assertTrue(QuietHours.isQuietAt("22:00", "07:00", "", "", DayOfWeek.MONDAY, LocalTime.of(23, 30)))
        assertTrue(QuietHours.isQuietAt("22:00", "07:00", "", "", DayOfWeek.TUESDAY, LocalTime.of(6, 30)))
        assertFalse(QuietHours.isQuietAt("22:00", "07:00", "", "", DayOfWeek.MONDAY, LocalTime.of(12, 0)))
    }
}
