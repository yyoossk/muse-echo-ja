package com.rusty.museecho.gadget

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ErrorCueTest {

    @Test
    fun playsWhenUiSoundsOnAndNotQuiet() {
        val cue = ErrorCue()
        assertTrue(cue.shouldPlay(1_000_000L, uiSounds = true, quiet = false))
    }

    @Test
    fun silentWhenUiSoundsOffOrQuiet() {
        val cue = ErrorCue()
        assertFalse(cue.shouldPlay(1_000_000L, uiSounds = false, quiet = false))
        assertFalse(cue.shouldPlay(1_000_000L, uiSounds = true, quiet = true))
    }

    @Test
    fun aBurstPlaysOnlyOncePerMinute() {
        val cue = ErrorCue()
        val t0 = 1_000_000L
        assertTrue(cue.shouldPlay(t0, uiSounds = true, quiet = false))
        assertFalse(cue.shouldPlay(t0 + 5_000L, uiSounds = true, quiet = false))
        assertFalse(cue.shouldPlay(t0 + 59_000L, uiSounds = true, quiet = false))
        assertTrue(cue.shouldPlay(t0 + 61_000L, uiSounds = true, quiet = false))
    }

    @Test
    fun aSuppressedCueDoesNotStartTheGap() {
        val cue = ErrorCue()
        val t0 = 1_000_000L
        assertFalse(cue.shouldPlay(t0, uiSounds = false, quiet = false))
        assertTrue(cue.shouldPlay(t0 + 1_000L, uiSounds = true, quiet = false))
    }
}
