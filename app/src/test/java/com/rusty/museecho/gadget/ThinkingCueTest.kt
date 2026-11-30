package com.rusty.museecho.gadget

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThinkingCueTest {

    @Test
    fun playsOnlyWhenUiSoundsOnAndNotQuiet() {
        assertTrue(ThinkingCue.shouldPlay(uiSounds = true, quiet = false))
        assertFalse(ThinkingCue.shouldPlay(uiSounds = false, quiet = false))
        assertFalse(ThinkingCue.shouldPlay(uiSounds = true, quiet = true))
        assertFalse(ThinkingCue.shouldPlay(uiSounds = false, quiet = true))
    }
}
