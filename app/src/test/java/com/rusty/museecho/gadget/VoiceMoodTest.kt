package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceMoodTest {

    @Test
    fun presetsStayInsideTheControlRanges() {
        for (mood in VoiceMood.entries) {
            assertTrue(mood.rate in SpeechRate.MIN..SpeechRate.MAX)
            assertTrue(mood.pitch in 0.5f..1.5f)
        }
    }

    @Test
    fun matchFindsEachPresetFromItsOwnValues() {
        for (mood in VoiceMood.entries) {
            assertEquals(mood, VoiceMood.match(mood.rate, mood.rate, mood.pitch))
        }
    }

    @Test
    fun matchIsNullForHandTunedValues() {
        assertNull(VoiceMood.match(1.1f, 1.1f, 1.0f))
        // The two engines at different rates is a hand-tuned state too.
        assertNull(VoiceMood.match(1.0f, 1.2f, 1.0f))
    }
}
