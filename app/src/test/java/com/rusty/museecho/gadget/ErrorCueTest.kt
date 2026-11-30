package com.rusty.museecho.gadget

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ErrorCueTest {

    @Test
    fun playsWhenItsOwnSettingIsOnAndNotQuiet() {
        val cue = ErrorCue()
        assertTrue(cue.shouldPlay(1_000_000L, enabled = true, quiet = false))
    }

    @Test
    fun silentWhenItsOwnSettingIsOffOrQuiet() {
        val cue = ErrorCue()
        assertFalse(cue.shouldPlay(1_000_000L, enabled = false, quiet = false))
        assertFalse(cue.shouldPlay(1_000_000L, enabled = true, quiet = true))
    }

    @Test
    fun freshInstallsHaveTheCueOn() {
        // The Prefs default for "error_cue" is this constant: a fresh
        // install must hear the cue without touching any setting.
        assertTrue(ErrorCue.DEFAULT_ON)
    }

    @Test
    fun aBurstPlaysOnlyOncePerMinute() {
        val cue = ErrorCue()
        val t0 = 1_000_000L
        assertTrue(cue.shouldPlay(t0, enabled = true, quiet = false))
        assertFalse(cue.shouldPlay(t0 + 5_000L, enabled = true, quiet = false))
        assertFalse(cue.shouldPlay(t0 + 59_000L, enabled = true, quiet = false))
        assertTrue(cue.shouldPlay(t0 + 61_000L, enabled = true, quiet = false))
    }

    @Test
    fun aSuppressedCueDoesNotStartTheGap() {
        val cue = ErrorCue()
        val t0 = 1_000_000L
        assertFalse(cue.shouldPlay(t0, enabled = false, quiet = false))
        assertTrue(cue.shouldPlay(t0 + 1_000L, enabled = true, quiet = false))
    }
}
