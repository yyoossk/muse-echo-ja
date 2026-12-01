package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Test

class DayLifeTest {
    @Test
    fun awayFor() {
        assertEquals("25分", DayLog.awayFor(25 * 60_000L))
        assertEquals("3時間10分", DayLog.awayFor((3 * 60 + 10) * 60_000L))
    }
}
