package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Round-5: the shared per-second tick's boundary math (see SecondTick). */
class SecondTickTest {
    @Test
    fun delayLandsOnTheNextBoundary() {
        assertEquals(1000L, SecondTick.delayToNextSecond(0L))
        assertEquals(999L, SecondTick.delayToNextSecond(1L))
        assertEquals(1L, SecondTick.delayToNextSecond(999L))
        assertEquals(1000L, SecondTick.delayToNextSecond(1000L))
        assertEquals(500L, SecondTick.delayToNextSecond(123_500L))
    }

    @Test
    fun delayIsNeverZeroOrNegative() {
        for (t in listOf(0L, 1L, 999L, 1000L, 86_400_123L)) {
            assertTrue(SecondTick.delayToNextSecond(t) in 1..1000)
        }
    }

    @Test
    fun advancePublishes() {
        SecondTick.advance(424_242L)
        assertEquals(424_242L, SecondTick.nowMs.value)
    }
}
