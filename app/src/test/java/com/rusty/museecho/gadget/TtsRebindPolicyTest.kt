package com.rusty.museecho.gadget

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The TTS rebind policy (round-9 lightweighting, see [TtsRebindPolicy]). */
class TtsRebindPolicyTest {
    @Test
    fun firstWholesaleFailureRebinds() {
        assertTrue(TtsRebindPolicy.shouldRebind(alreadyRetried = false, speakResult = TtsRebindPolicy.TTS_ERROR))
    }

    @Test
    fun alreadyRetriedNeverRebindsAgain() {
        assertFalse(TtsRebindPolicy.shouldRebind(alreadyRetried = true, speakResult = TtsRebindPolicy.TTS_ERROR))
    }

    @Test
    fun successNeverRebinds() {
        // TextToSpeech.SUCCESS is 0.
        assertFalse(TtsRebindPolicy.shouldRebind(alreadyRetried = false, speakResult = 0))
    }
}
