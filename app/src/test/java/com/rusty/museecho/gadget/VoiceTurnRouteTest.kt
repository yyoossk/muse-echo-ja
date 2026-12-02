package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The voice-turn send decision: on-device Japanese text when the
 * SenseVoice model transcribed the note, the audio as before in every
 * other case.
 * (Nothing-spoken notes never reach this decision; VoiceRecorder's
 * shouldSend gate stops them in stop(), covered by VoiceRecorderTest.)
 */
class VoiceTurnRouteTest {

    @Test
    fun transcriptWithModelSendsText() {
        assertEquals(
            VoiceTurnRoute.Send.TEXT,
            VoiceTurnRoute.decide(modelPresent = true, transcript = "天気を教えて"),
        )
    }

    @Test
    fun transcriptTextIsTrimmed() {
        assertEquals("天気を教えて", VoiceTurnRoute.textToSend("  天気を教えて \n"))
        assertEquals(
            VoiceTurnRoute.Send.TEXT,
            VoiceTurnRoute.decide(modelPresent = true, transcript = "  天気を教えて "),
        )
    }

    @Test
    fun noModelSendsAudio() {
        // Without the model no transcription is even attempted (null
        // transcript), and a hypothetical transcript must not win either.
        assertEquals(
            VoiceTurnRoute.Send.AUDIO,
            VoiceTurnRoute.decide(modelPresent = false, transcript = null),
        )
        assertEquals(
            VoiceTurnRoute.Send.AUDIO,
            VoiceTurnRoute.decide(modelPresent = false, transcript = "天気を教えて"),
        )
    }

    @Test
    fun failedTranscriptionSendsAudio() {
        assertEquals(
            VoiceTurnRoute.Send.AUDIO,
            VoiceTurnRoute.decide(modelPresent = true, transcript = null),
        )
    }

    @Test
    fun emptyTranscriptionSendsAudio() {
        assertEquals(
            VoiceTurnRoute.Send.AUDIO,
            VoiceTurnRoute.decide(modelPresent = true, transcript = ""),
        )
        assertEquals(
            VoiceTurnRoute.Send.AUDIO,
            VoiceTurnRoute.decide(modelPresent = true, transcript = "  \n "),
        )
    }

    @Test
    fun settingOffSendsAudioEvenWithTranscript() {
        // The speed-priority mode (「端末で文字起こしする」 off): the
        // note goes as audio no matter what a transcription would say.
        assertEquals(
            VoiceTurnRoute.Send.AUDIO,
            VoiceTurnRoute.decide(modelPresent = true, transcript = "天気を教えて", enabled = false),
        )
        assertEquals(
            VoiceTurnRoute.Send.AUDIO,
            VoiceTurnRoute.decide(modelPresent = false, transcript = null, enabled = false),
        )
    }
}
