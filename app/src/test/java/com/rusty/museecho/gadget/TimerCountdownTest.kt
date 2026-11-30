package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TimerCountdownTest {

    @Test
    fun silentUntilTheLastThreeSeconds() {
        val cd = TimerCountdown()
        val due = 100_000L
        assertNull(cd.next("a", due, due - 10_000L))
        assertNull(cd.next("a", due, due - 3_500L))
    }

    @Test
    fun countsThreeTwoOneOnceEach() {
        val cd = TimerCountdown()
        val due = 100_000L
        assertEquals(3, cd.next("a", due, due - 3_000L))
        assertNull(cd.next("a", due, due - 2_900L))
        assertEquals(2, cd.next("a", due, due - 2_000L))
        assertEquals(1, cd.next("a", due, due - 1_000L))
        assertNull(cd.next("a", due, due))
    }

    @Test
    fun aLateTickSkipsDownNeverUp() {
        val cd = TimerCountdown()
        val due = 100_000L
        assertEquals(2, cd.next("a", due, due - 1_500L))
        assertEquals(1, cd.next("a", due, due - 400L))
    }

    @Test
    fun timersAreTrackedSeparately() {
        val cd = TimerCountdown()
        val due = 100_000L
        assertEquals(3, cd.next("a", due, due - 3_000L))
        assertEquals(3, cd.next("b", due, due - 3_000L))
        cd.retainOnly(setOf("b"))
        // "a" was forgotten, so its 3 is offered again; "b" keeps its place.
        assertEquals(3, cd.next("a", due, due - 3_000L))
        assertNull(cd.next("b", due, due - 2_900L))
    }

    @Test
    fun wordsAreKanjiNumerals() {
        assertEquals("三", TimerCountdown.word(3))
        assertEquals("二", TimerCountdown.word(2))
        assertEquals("一", TimerCountdown.word(1))
    }
}
