package com.rusty.museecho.gadget

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThinkingCueTest {

    @Test
    fun playsOnlyWhenItsOwnSettingIsOnAndNotQuiet() {
        assertTrue(ThinkingCue.shouldPlay(enabled = true, quiet = false))
        assertFalse(ThinkingCue.shouldPlay(enabled = false, quiet = false))
        assertFalse(ThinkingCue.shouldPlay(enabled = true, quiet = true))
        assertFalse(ThinkingCue.shouldPlay(enabled = false, quiet = true))
    }

    @Test
    fun freshInstallsHaveTheCueOn() {
        // The Prefs default for "thinking_cue" is this constant: a fresh
        // install must hear the cue without touching any setting. (It used
        // to ride on the UI-sounds setting, whose default is off.)
        assertTrue(ThinkingCue.DEFAULT_ON)
    }

    @Test
    fun gateFiresOncePerWait() {
        val gate = ThinkingCueGate()
        assertTrue(gate.tryFire())
        // The direct call site and the talk-state collector both ask:
        // only the first gets through.
        assertFalse(gate.tryFire())
        gate.reset()
        assertTrue(gate.tryFire())
    }
}
