package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Decode threads follow the device's core count, bounded so the
 * recogniser never starves the rest of the app (and never drops below
 * the two threads the first SenseVoice build used).
 */
class SenseVoiceConfigTest {

    @Test
    fun threadsClampToRange() {
        assertEquals(2, SenseVoiceConfig.threadsFor(0))
        assertEquals(2, SenseVoiceConfig.threadsFor(1))
        assertEquals(2, SenseVoiceConfig.threadsFor(2))
        assertEquals(3, SenseVoiceConfig.threadsFor(3))
        assertEquals(4, SenseVoiceConfig.threadsFor(4))
        assertEquals(4, SenseVoiceConfig.threadsFor(8))
    }

    @Test
    fun transcriptionDefaultsOn() {
        // The speed-priority mode is opt-out: a fresh install
        // transcribes on the device (same pin pattern as MicDefaultsTest).
        assertTrue(Prefs.TRANSCRIBE_ON_DEVICE_DEFAULT)
    }
}
