package com.rusty.museecho.gadget

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The SenseVoice recogniser's memory bounds: preloaded for fast
 * starts, but released under system pressure or after a long idle,
 * and never decoded with when memory is already tight (the note then
 * goes as audio).
 */
class SenseVoiceMemoryTest {

    @Test
    fun fallbackWhenSystemSaysLowMemory() {
        assertTrue(SenseVoiceMemory.shouldFallback(Long.MAX_VALUE, lowMemory = true))
    }

    @Test
    fun fallbackBelowTheAvailableBound() {
        assertTrue(SenseVoiceMemory.shouldFallback(SenseVoiceMemory.LOW_AVAILABLE_BYTES - 1, lowMemory = false))
        assertFalse(SenseVoiceMemory.shouldFallback(SenseVoiceMemory.LOW_AVAILABLE_BYTES, lowMemory = false))
        assertFalse(SenseVoiceMemory.shouldFallback(SenseVoiceMemory.LOW_AVAILABLE_BYTES * 4, lowMemory = false))
    }

    @Test
    fun trimReleasesAtCriticalAndModerate() {
        assertTrue(SenseVoiceMemory.shouldReleaseForTrim(SenseVoiceMemory.TRIM_RUNNING_CRITICAL))
        assertTrue(SenseVoiceMemory.shouldReleaseForTrim(SenseVoiceMemory.TRIM_MODERATE))
        assertTrue(SenseVoiceMemory.shouldReleaseForTrim(80)) // TRIM_MEMORY_COMPLETE
        assertFalse(SenseVoiceMemory.shouldReleaseForTrim(5)) // TRIM_MEMORY_RUNNING_MODERATE
        assertFalse(SenseVoiceMemory.shouldReleaseForTrim(10)) // TRIM_MEMORY_RUNNING_LOW
        assertFalse(SenseVoiceMemory.shouldReleaseForTrim(20)) // TRIM_MEMORY_UI_HIDDEN
        assertFalse(SenseVoiceMemory.shouldReleaseForTrim(40)) // TRIM_MEMORY_BACKGROUND
    }

    @Test
    fun idleReleaseAfterTenMinutes() {
        val now = 100 * 60_000L
        assertFalse(SenseVoiceMemory.idleExpired(0L, now))
        assertFalse(SenseVoiceMemory.idleExpired(now - SenseVoiceMemory.IDLE_RELEASE_MS + 1, now))
        assertTrue(SenseVoiceMemory.idleExpired(now - SenseVoiceMemory.IDLE_RELEASE_MS, now))
        assertTrue(SenseVoiceMemory.idleExpired(now - SenseVoiceMemory.IDLE_RELEASE_MS * 3, now))
    }
}
