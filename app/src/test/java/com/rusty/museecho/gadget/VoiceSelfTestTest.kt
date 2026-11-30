package com.rusty.museecho.gadget

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceSelfTestTest {
    private val week = VoiceSelfTest.INTERVAL_MS

    @Test
    fun dueOnlyWithAModelAndAfterAWeek() {
        val now = 100 * week
        assertFalse(VoiceSelfTest.isDue(false, 0L, now)) // nothing installed: nothing to test
        assertTrue(VoiceSelfTest.isDue(true, 0L, now)) // never run: due at once
        assertFalse(VoiceSelfTest.isDue(true, now - week + 1, now)) // ran just under a week ago
        assertTrue(VoiceSelfTest.isDue(true, now - week, now)) // a week has passed
    }

    @Test
    fun speechShapedAudioIsHealthy() {
        // Two seconds of a ±0.3 alternating signal at 16 kHz: peak and
        // RMS comfortably above the floors, a plausible length.
        val samples = FloatArray(32_000) { if (it % 2 == 0) 0.3f else -0.3f }
        assertTrue(VoiceSelfTest.healthy(samples, 16_000))
    }

    @Test
    fun silenceAndGarbageAreBroken() {
        assertFalse(VoiceSelfTest.healthy(FloatArray(32_000), 16_000)) // digital silence
        assertFalse(VoiceSelfTest.healthy(FloatArray(0), 16_000)) // nothing generated
        assertFalse(VoiceSelfTest.healthy(FloatArray(32_000) { 0.001f }, 16_000)) // near-silent hum
        assertFalse(VoiceSelfTest.healthy(FloatArray(100) { 0.5f }, 16_000)) // a click, not a sentence
        assertFalse(VoiceSelfTest.healthy(FloatArray(32_000) { 0.3f }, 0)) // no sample rate
    }
}
