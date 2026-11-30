package com.rusty.museecho.gadget

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingCueTest {

    @Test
    fun playsOnlyWhenItsOwnSettingIsOnAndNotQuiet() {
        assertTrue(PairingCue.shouldPlay(enabled = true, quiet = false))
        assertFalse(PairingCue.shouldPlay(enabled = false, quiet = false))
        assertFalse(PairingCue.shouldPlay(enabled = true, quiet = true))
        assertFalse(PairingCue.shouldPlay(enabled = false, quiet = true))
    }

    @Test
    fun freshInstallsHaveTheCueOn() {
        // The Prefs default for "pairing_cue" is this constant: a fresh
        // install must hear the chime without touching any setting.
        assertTrue(PairingCue.DEFAULT_ON)
    }
}
