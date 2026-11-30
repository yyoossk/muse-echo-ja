package com.rusty.museecho.update

import java.time.LocalTime
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateWindowTest {
    @Test
    fun disabledMeansAlwaysAllowed() {
        assertTrue(UpdateWindow.isAllowed(false, "08:00", "22:00", LocalTime.of(3, 0)))
        assertTrue(UpdateWindow.isAllowed(false, "08:00", "22:00", LocalTime.of(12, 0)))
    }

    @Test
    fun insideAndOutsideADaytimeWindow() {
        assertTrue(UpdateWindow.isAllowed(true, "08:00", "22:00", LocalTime.of(8, 0)))
        assertTrue(UpdateWindow.isAllowed(true, "08:00", "22:00", LocalTime.of(21, 59)))
        assertFalse(UpdateWindow.isAllowed(true, "08:00", "22:00", LocalTime.of(7, 59)))
        assertFalse(UpdateWindow.isAllowed(true, "08:00", "22:00", LocalTime.of(22, 0)))
        assertFalse(UpdateWindow.isAllowed(true, "08:00", "22:00", LocalTime.of(3, 0)))
    }

    @Test
    fun overnightWindowWrapsMidnight() {
        assertTrue(UpdateWindow.isAllowed(true, "21:00", "06:00", LocalTime.of(23, 30)))
        assertTrue(UpdateWindow.isAllowed(true, "21:00", "06:00", LocalTime.of(5, 59)))
        assertFalse(UpdateWindow.isAllowed(true, "21:00", "06:00", LocalTime.of(12, 0)))
    }

    @Test
    fun degenerateWindowsAllowEverything() {
        assertTrue(UpdateWindow.isAllowed(true, "08:00", "08:00", LocalTime.of(3, 0))) // start == end: all day
        assertTrue(UpdateWindow.isAllowed(true, "xx", "22:00", LocalTime.of(3, 0))) // unparseable: never blocks
    }
}
