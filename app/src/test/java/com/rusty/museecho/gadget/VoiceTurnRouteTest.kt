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
    fun unusableReasonDistinguishesAbsentFromUnverified() {
        assertEquals(AudioFallback.MODEL_ABSENT, VoiceTurnRoute.unusableReason(modelPresent = false))
        assertEquals(AudioFallback.MODEL_UNVERIFIED, VoiceTurnRoute.unusableReason(modelPresent = true))
    }

    @Test
    fun fallbackReasonTextsAreTheOnScreenLines() {
        // These are the exact lines the muse screen (and the
        // dashboard captions) show when a note goes as audio with
        // on-device transcription on. The old single generic line
        // ("端末で文字起こしできなかったため、音声で送信しました")
        // is gone: every stage now names itself.
        assertEquals("文字起こしモデルがないため、音声で送信しました", AudioFallback.MODEL_ABSENT.text)
        assertEquals("モデルの確認が終わっていないため、音声で送信しました", AudioFallback.MODEL_UNVERIFIED.text)
        assertEquals("端末のメモリ不足のため、音声で送信しました", AudioFallback.MEMORY_CRITICAL.text)
        assertEquals("モデルをダウンロード中のため、音声で送信しました", AudioFallback.DOWNLOAD_ACTIVE.text)
        assertEquals("文字起こしプロセスにつながらなかったため、音声で送信しました", AudioFallback.STT_BIND_FAILED.text)
        assertEquals("文字起こしモデルを読み込めなかったため、音声で送信しました", AudioFallback.STT_MODEL_LOAD_FAILED.text)
        assertEquals("文字起こしが途中で止まったため、音声で送信しました", AudioFallback.STT_DECODE_ABORTED.text)
        assertEquals("文字起こし結果が空だったため、音声で送信しました", AudioFallback.STT_EMPTY_RESULT.text)
    }

    @Test
    fun reasonForMapsEachStageToItsOwnReason() {
        // A reply with text: no reason at all (the note goes as text).
        assertEquals(null, VoiceTurnRoute.reasonFor(TranscriptOutcome.Replied("天気を教えて")))
        // A blank reply is a genuine empty result only when the
        // :stt side reported no failure stage of its own.
        assertEquals(
            AudioFallback.STT_EMPTY_RESULT,
            VoiceTurnRoute.reasonFor(TranscriptOutcome.Replied("")),
        )
        assertEquals(
            AudioFallback.STT_EMPTY_RESULT,
            VoiceTurnRoute.reasonFor(TranscriptOutcome.Replied("  ")),
        )
        // The :stt side's stages ride the reply: model load, the
        // :stt-side memory gate, and a decode that threw.
        assertEquals(
            AudioFallback.STT_MODEL_LOAD_FAILED,
            VoiceTurnRoute.reasonFor(TranscriptOutcome.Replied("", SttFailure.MODEL_LOAD_FAILED)),
        )
        assertEquals(
            AudioFallback.MEMORY_CRITICAL,
            VoiceTurnRoute.reasonFor(TranscriptOutcome.Replied("", SttFailure.MEMORY_CRITICAL)),
        )
        assertEquals(
            AudioFallback.STT_DECODE_ABORTED,
            VoiceTurnRoute.reasonFor(TranscriptOutcome.Replied("", SttFailure.DECODE_FAILED)),
        )
        // Failures that never produce a reply are recorded by the client.
        assertEquals(AudioFallback.STT_BIND_FAILED, VoiceTurnRoute.reasonFor(TranscriptOutcome.BindFailed))
        assertEquals(AudioFallback.STT_DECODE_ABORTED, VoiceTurnRoute.reasonFor(TranscriptOutcome.SendFailed))
        assertEquals(AudioFallback.STT_DECODE_ABORTED, VoiceTurnRoute.reasonFor(TranscriptOutcome.NoReply))
        // A superseded turn shows nothing.
        assertEquals(null, VoiceTurnRoute.reasonFor(TranscriptOutcome.Cancelled))
    }

    @Test
    fun shouldRetryOnlyProcessFailures() {
        // The process never answered: one rebind-and-retry.
        assertEquals(true, VoiceTurnRoute.shouldRetry(TranscriptOutcome.BindFailed))
        assertEquals(true, VoiceTurnRoute.shouldRetry(TranscriptOutcome.SendFailed))
        assertEquals(true, VoiceTurnRoute.shouldRetry(TranscriptOutcome.NoReply))
        // A reply that arrived is the decode's answer, even blank.
        assertEquals(false, VoiceTurnRoute.shouldRetry(TranscriptOutcome.Replied("天気を教えて")))
        assertEquals(false, VoiceTurnRoute.shouldRetry(TranscriptOutcome.Replied("")))
        assertEquals(false, VoiceTurnRoute.shouldRetry(TranscriptOutcome.Replied("", SttFailure.MODEL_LOAD_FAILED)))
        // A superseded turn is not retried.
        assertEquals(false, VoiceTurnRoute.shouldRetry(TranscriptOutcome.Cancelled))
    }

    @Test
    fun retryResolvesToTheSecondAttemptsStage() {
        // First attempt dies mid-request, second attempt's bind
        // fails: the note falls back to audio with the SECOND
        // attempt's stage, not the first's.
        val first = TranscriptOutcome.NoReply
        assertEquals(true, VoiceTurnRoute.shouldRetry(first))
        val second = TranscriptOutcome.BindFailed
        // The second attempt is itself a retryable failure, but the
        // facade retries at most once (a single if in transcribe(),
        // not a loop): the note falls back to audio with the SECOND
        // attempt's stage, not the first's.
        assertEquals(AudioFallback.STT_BIND_FAILED, VoiceTurnRoute.reasonFor(second))
        // First attempt fails, second succeeds: no reason at all.
        val recovered = TranscriptOutcome.Replied("天気を教えて")
        assertEquals(null, VoiceTurnRoute.reasonFor(recovered))
        // First attempt fails, second's decode genuinely returns
        // nothing: the empty-result stage, not the first failure.
        val emptySecond = TranscriptOutcome.Replied("")
        assertEquals(AudioFallback.STT_EMPTY_RESULT, VoiceTurnRoute.reasonFor(emptySecond))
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
