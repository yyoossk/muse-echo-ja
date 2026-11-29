package com.rusty.museecho.gadget

import java.time.DayOfWeek
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmallGadgetTest {
    @Test
    fun quietWindowsWrapMidnight() {
        assertTrue(QuietHours.inWindow("22:00", "07:00", LocalTime.of(23, 30)))
        assertTrue(QuietHours.inWindow("22:00", "07:00", LocalTime.of(3, 0)))
        assertFalse(QuietHours.inWindow("22:00", "07:00", LocalTime.of(7, 0)))
        assertFalse(QuietHours.inWindow("22:00", "07:00", LocalTime.of(12, 0)))
        assertTrue(QuietHours.inWindow("13:00", "15:00", LocalTime.of(14, 0)))
        assertEquals(LocalTime.of(7, 5), QuietHours.parse("7:05"))
    }

    @Test
    fun quietWeekendWindowDiffersFromWeekday() {
        // Weekdays 22:00-07:00, weekends 23:30-09:00.
        fun at(day: DayOfWeek, h: Int, m: Int) =
            QuietHours.isQuietAt("22:00", "07:00", "23:30", "09:00", day, LocalTime.of(h, m))
        // Saturday night starts later: 23:00 is still awake on Saturday, quiet on Monday.
        assertFalse(at(DayOfWeek.SATURDAY, 23, 0))
        assertTrue(at(DayOfWeek.MONDAY, 23, 0))
        assertTrue(at(DayOfWeek.SATURDAY, 23, 45))
        // Sunday morning sleeps in: 08:00 is quiet on Sunday, over on Tuesday.
        assertTrue(at(DayOfWeek.SUNDAY, 8, 0))
        assertFalse(at(DayOfWeek.TUESDAY, 8, 0))
        assertFalse(at(DayOfWeek.SUNDAY, 9, 0))
        // Friday is a weekday even late; Sunday uses the weekend window too.
        assertTrue(at(DayOfWeek.FRIDAY, 22, 30))
        assertFalse(at(DayOfWeek.SUNDAY, 22, 30))
    }

    @Test
    fun quietWeekendBlankFallsBackToWeekday() {
        // Both blank: Saturday behaves exactly like a weekday.
        assertTrue(QuietHours.isQuietAt("22:00", "07:00", "", "", DayOfWeek.SATURDAY, LocalTime.of(23, 0)))
        assertFalse(QuietHours.isQuietAt("22:00", "07:00", "", "", DayOfWeek.SUNDAY, LocalTime.of(12, 0)))
        // Only the weekend end set: start falls back, end is the weekend one.
        assertTrue(QuietHours.isQuietAt("22:00", "07:00", "", "09:00", DayOfWeek.SATURDAY, LocalTime.of(8, 0)))
        assertFalse(QuietHours.isQuietAt("22:00", "07:00", "", "09:00", DayOfWeek.WEDNESDAY, LocalTime.of(8, 0)))
        // Only the weekend start set: end falls back.
        assertFalse(QuietHours.isQuietAt("22:00", "07:00", "23:30", "", DayOfWeek.SATURDAY, LocalTime.of(23, 0)))
        assertTrue(QuietHours.isQuietAt("22:00", "07:00", "23:30", "", DayOfWeek.SATURDAY, LocalTime.of(6, 0)))
    }

    @Test
    fun speechDropsMarkdownAndUrls() {
        val md = "## Today\n- **Rain** at 3pm\n- see [radar](https://x.test/r)\n\nMore at https://x.test/long ![map](https://x.test/m.png)"
        assertEquals("Today\nRain at 3pm\nsee radar\nMore at a link", Markdown.toSpeech(md))
    }
}
