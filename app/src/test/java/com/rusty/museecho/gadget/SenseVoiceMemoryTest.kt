package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The SenseVoice recogniser's memory bounds: preloaded for fast
 * starts, but released under system pressure or after a long idle,
 * and a decode is skipped only when memory is critically low (the
 * note then goes as audio).
 */
class SenseVoiceMemoryTest {

    @Test
    fun fallbackOnlyBelowTheCriticalBound() {
        assertTrue(SenseVoiceMemory.shouldFallback(SenseVoiceMemory.CRITICAL_AVAILABLE_BYTES - 1, lowMemory = false))
        assertFalse(SenseVoiceMemory.shouldFallback(SenseVoiceMemory.CRITICAL_AVAILABLE_BYTES, lowMemory = false))
        assertFalse(SenseVoiceMemory.shouldFallback(SenseVoiceMemory.CRITICAL_AVAILABLE_BYTES * 4, lowMemory = false))
    }

    @Test
    fun lowMemoryFlagAloneNoLongerSkipsADecode() {
        // The old gate skipped on the system's low-memory flag alone,
        // which on a 1 GB device is set almost all the time — that is
        // what silently disabled transcription. The flag now only
        // matters together with a critically low reading.
        assertFalse(SenseVoiceMemory.shouldFallback(Long.MAX_VALUE, lowMemory = true))
        assertFalse(SenseVoiceMemory.shouldFallback(SenseVoiceMemory.LOW_AVAILABLE_BYTES, lowMemory = true))
        assertTrue(SenseVoiceMemory.shouldFallback(SenseVoiceMemory.CRITICAL_AVAILABLE_BYTES - 1, lowMemory = true))
    }

    @Test
    fun theOldAvailableBoundNoLongerSkipsADecode() {
        // Readings between the critical bound and the old 256 MB
        // bound used to skip the attempt (and release the
        // recogniser); they now decode.
        assertFalse(SenseVoiceMemory.shouldFallback(SenseVoiceMemory.LOW_AVAILABLE_BYTES - 1, lowMemory = false))
        assertFalse(SenseVoiceMemory.shouldFallback(SenseVoiceMemory.LOW_AVAILABLE_BYTES, lowMemory = false))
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
    fun idleReleaseAfterTheBound() {
        val now = 100 * 60_000L
        assertFalse(SenseVoiceMemory.idleExpired(0L, now))
        assertFalse(SenseVoiceMemory.idleExpired(now - SenseVoiceMemory.IDLE_RELEASE_MS + 1, now))
        assertTrue(SenseVoiceMemory.idleExpired(now - SenseVoiceMemory.IDLE_RELEASE_MS, now))
        assertTrue(SenseVoiceMemory.idleExpired(now - SenseVoiceMemory.IDLE_RELEASE_MS * 3, now))
    }

    @Test
    fun idleBoundIsThreeMinutes() {
        // Round 2: the resident recogniser is released sooner.
        assertEquals(3 * 60_000L, SenseVoiceMemory.IDLE_RELEASE_MS)
    }

    @Test
    fun idleExpiresSoonerWhenMemoryIsTight() {
        val now = 100 * 60_000L
        val tight = SenseVoiceMemory.LOW_AVAILABLE_BYTES - 1
        // 31 s unused: past the tight-memory bound, well inside the normal one.
        assertTrue(SenseVoiceMemory.idleExpired(now - 31_000L, now, tight))
        assertFalse(SenseVoiceMemory.idleExpired(now - 31_000L, now, Long.MAX_VALUE))
        // 29 s unused: inside both bounds.
        assertFalse(SenseVoiceMemory.idleExpired(now - 29_000L, now, tight))
    }
}
