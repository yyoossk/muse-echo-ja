package com.rusty.museecho.gadget

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The no-speech rule: a recording that captured nothing spoken is
 * never sent to Muse. Every recording path (wake word, talk button,
 * follow-up, barge-in, max-duration cutoff) ends in
 * [VoiceRecorder.stop], whose gate is [VoiceRecorder.shouldSend];
 * these cases pin that gate.
 */
class VoiceRecorderTest {

    private val minBytes = VoiceRecorder.RATE * 2 * VoiceRecorder.MIN_MS / 1000

    @Test
    fun nothingSpokenIsNeverSent() {
        // Even a long recording (e.g. the 25 s hands-free limit or the
        // 90 s cap) sends nothing when nobody spoke.
        assertFalse(VoiceRecorder.shouldSend(spoke = false, pcmBytes = minBytes))
        assertFalse(VoiceRecorder.shouldSend(spoke = false, pcmBytes = VoiceRecorder.RATE * 2 * 90))
        assertFalse(VoiceRecorder.shouldSend(spoke = false, pcmBytes = 0))
    }

    @Test
    fun spokenButTooShortIsNotSent() {
        assertFalse(VoiceRecorder.shouldSend(spoke = true, pcmBytes = minBytes - 2))
        assertFalse(VoiceRecorder.shouldSend(spoke = true, pcmBytes = 0))
    }

    @Test
    fun spokenAndLongEnoughIsSent() {
        assertTrue(VoiceRecorder.shouldSend(spoke = true, pcmBytes = minBytes))
        assertTrue(VoiceRecorder.shouldSend(spoke = true, pcmBytes = minBytes * 4))
    }
}
