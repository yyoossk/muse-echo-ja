package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Round-5: periodic-job start staggering (see PeriodicStagger). */
class PeriodicStaggerTest {
    @Test
    fun offsetsStayInsideTheWindow() {
        for (key in listOf("watchTv", "watchServer", "housekeeping", "refreshWeather", "watchFrame")) {
            val off = PeriodicStagger.offsetMs(key, 60_000L)
            assertTrue("$key -> $off", off in 0 until 60_000L)
        }
    }

    @Test
    fun offsetsAreStablePerKey() {
        assertEquals(
            PeriodicStagger.offsetMs("watchServer", 180_000L),
            PeriodicStagger.offsetMs("watchServer", 180_000L),
        )
    }

    @Test
    fun differentJobsSpread() {
        val offs = listOf("watchTv", "watchMuseElsewhere", "watchServer", "refreshWeather",
            "watchLaptop", "watchDesktop", "watchPresence", "watchFrame")
            .map { PeriodicStagger.offsetMs(it, 60_000L) }
        // Not all eight land on the same start second.
        assertTrue(offs.distinct().size > 1)
    }

    @Test
    fun nonPositiveWindowMeansNoStagger() {
        assertEquals(0L, PeriodicStagger.offsetMs("watchTv", 0L))
        assertEquals(0L, PeriodicStagger.offsetMs("watchTv", -5L))
    }
}
