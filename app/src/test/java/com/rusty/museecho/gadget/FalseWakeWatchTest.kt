package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FalseWakeWatchTest {
    private val now = 1_000_000_000L
    private val min = 60_000L

    @Test
    fun recordPrunesOutsideTheWindow() {
        val events = FalseWakeWatch.record(listOf(now - 11 * min, now - 5 * min), now)
        assertEquals(listOf(now - 5 * min, now), events)
        assertEquals(2, FalseWakeWatch.countInWindow(events, now))
        assertEquals(0, FalseWakeWatch.countInWindow(events, now + 20 * min))
    }

    @Test
    fun suggestsAfterThreeNoSpeechWakes() {
        val events = listOf(now - 9 * min, now - 4 * min, now)
        assertTrue(FalseWakeWatch.shouldSuggest(events, WakeWord.Sensitivity.HIGH, 0L, now))
        assertTrue(FalseWakeWatch.shouldSuggest(events, WakeWord.Sensitivity.MEDIUM, 0L, now))
        assertFalse(FalseWakeWatch.shouldSuggest(events.drop(1), WakeWord.Sensitivity.HIGH, 0L, now))
    }

    @Test
    fun noSuggestionAtTheStrictestOrDuringCooldown() {
        val events = listOf(now - 9 * min, now - 4 * min, now)
        // Already strictest: nothing stricter to suggest.
        assertFalse(FalseWakeWatch.shouldSuggest(events, WakeWord.Sensitivity.LOW, 0L, now))
        // Suggested half an hour ago: don't nag.
        assertFalse(FalseWakeWatch.shouldSuggest(events, WakeWord.Sensitivity.HIGH, now - 30 * min, now))
        // Suggested two hours ago: fair to mention again.
        assertTrue(FalseWakeWatch.shouldSuggest(events, WakeWord.Sensitivity.HIGH, now - 120 * min, now))
    }

    @Test
    fun stricterStepsDown() {
        assertEquals(WakeWord.Sensitivity.MEDIUM, FalseWakeWatch.stricter(WakeWord.Sensitivity.HIGH))
        assertEquals(WakeWord.Sensitivity.LOW, FalseWakeWatch.stricter(WakeWord.Sensitivity.MEDIUM))
        assertEquals(WakeWord.Sensitivity.LOW, FalseWakeWatch.stricter(WakeWord.Sensitivity.LOW))
    }

    @Test
    fun encodingRoundTrips() {
        val events = listOf(123L, 456_000L, 789_000_000L)
        assertEquals(events, FalseWakeWatch.decode(FalseWakeWatch.encode(events)))
        assertEquals(emptyList<Long>(), FalseWakeWatch.decode(null))
        assertEquals(emptyList<Long>(), FalseWakeWatch.decode(""))
        assertEquals(listOf(42L), FalseWakeWatch.decode("x, 42 ,y"))
    }
}
