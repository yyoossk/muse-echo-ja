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
    fun threadsFollowNoteLength() {
        // Short notes: the minimum, whatever the device (sherpa's
        // parallel overhead outweighs the split on a few seconds).
        assertEquals(2, SenseVoiceConfig.threadsFor(4, seconds = 0))
        assertEquals(2, SenseVoiceConfig.threadsFor(4, seconds = 5))
        assertEquals(2, SenseVoiceConfig.threadsFor(8, seconds = SenseVoiceConfig.LONG_NOTE_SECONDS - 1))
        // Long notes: the device's full (bounded) share.
        assertEquals(4, SenseVoiceConfig.threadsFor(4, seconds = SenseVoiceConfig.LONG_NOTE_SECONDS))
        assertEquals(4, SenseVoiceConfig.threadsFor(8, seconds = 90))
        assertEquals(3, SenseVoiceConfig.threadsFor(3, seconds = 60))
        // A 1-core device never goes below the minimum, long or short.
        assertEquals(2, SenseVoiceConfig.threadsFor(1, seconds = 90))
    }

    @Test
    fun transcriptionDefaultsOn() {
        // The speed-priority mode is opt-out: a fresh install
        // transcribes on the device (same pin pattern as MicDefaultsTest).
        assertTrue(Prefs.TRANSCRIBE_ON_DEVICE_DEFAULT)
    }
}
