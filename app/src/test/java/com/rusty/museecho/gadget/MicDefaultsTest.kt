package com.rusty.museecho.gadget

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The mic is on from the start: wake-word listening defaults ON and the
 * mic is never off unless the user switched it off. A default of OFF
 * for the wake word made fresh installs ignore the wake word until the
 * user found the toggle — the opposite of the intended design. Prefs
 * itself needs Android's SharedPreferences, so the pins live on the
 * constants the getters fall back to.
 */
class MicDefaultsTest {

    @Test
    fun wakeWordListeningDefaultsOn() {
        assertTrue(Prefs.WAKE_WORD_ENABLED_DEFAULT)
    }

    @Test
    fun micDefaultsToOn() {
        assertFalse(Prefs.MIC_OFF_DEFAULT)
    }
}
