package com.rusty.museecho.gadget

/**
 * How a finished voice note is sent (see GadgetService's sendVoiceTurn).
 *
 * The note itself is already gated by [VoiceRecorder.shouldSend] — a note
 * nobody spoke into never reaches this decision. What is decided here is
 * only whether the note goes as on-device Japanese text or as audio.
 *
 * Pure and unit-tested: the SenseVoice transcription itself happens on
 * the service's background thread and only its outcome (a transcript, or
 * null when it failed) feeds in.
 */
object VoiceTurnRoute {
    enum class Send { TEXT, AUDIO }

    /**
     * TEXT only when on-device transcription is enabled on this
     * device (the 「端末で文字起こしする」 setting — OFF is the
     * speed-priority mode), the SenseVoice model was on the device,
     * and the transcription produced something non-blank. Anything
     * else — setting off, no model, a failed transcription (null), an
     * empty transcript — keeps the audio path, so the turn is never
     * lost to the attempt.
     */
    fun decide(modelPresent: Boolean, transcript: String?, enabled: Boolean = true): Send =
        if (enabled && modelPresent && !transcript.isNullOrBlank()) Send.TEXT else Send.AUDIO

    /** The text to send when [decide] says TEXT: the transcript, trimmed. */
    fun textToSend(transcript: String?): String = transcript?.trim().orEmpty()

    /**
     * The [AudioFallback] to show when the model can't be used at
     * all: no files on the device, or files whose verification
     * hasn't passed (yet).
     */
    fun unusableReason(modelPresent: Boolean): AudioFallback =
        if (modelPresent) AudioFallback.MODEL_UNVERIFIED else AudioFallback.MODEL_ABSENT

    /**
     * The [AudioFallback] to show for a finished transcription
     * attempt, or null when the attempt produced text (the note
     * goes as text) or was superseded by a newer turn (nothing is
     * shown at all). When the first attempt was retried, [SenseVoice]
     * resolves the retry before calling this, so the reason is the
     * SECOND attempt's stage.
     */
    fun reasonFor(outcome: TranscriptOutcome): AudioFallback? = when (outcome) {
        is TranscriptOutcome.Replied -> reasonForReply(outcome.text, outcome.failure)
        TranscriptOutcome.BindFailed -> AudioFallback.STT_BIND_FAILED
        TranscriptOutcome.SendFailed -> AudioFallback.STT_DECODE_ABORTED
        TranscriptOutcome.NoReply -> AudioFallback.STT_DECODE_ABORTED
        TranscriptOutcome.Cancelled -> null
    }

    /**
     * Whether a failed attempt is worth one rebind-and-retry (see
     * [SenseVoice]): only failures where the :stt process never
     * answered — a failed bind, a failed send, no reply at all. A
     * reply that arrived (even an empty one) is the decode's answer
     * and is not re-run, and a superseded turn is not retried.
     */
    fun shouldRetry(outcome: TranscriptOutcome): Boolean = when (outcome) {
        TranscriptOutcome.BindFailed,
        TranscriptOutcome.SendFailed,
        TranscriptOutcome.NoReply -> true
        is TranscriptOutcome.Replied,
        TranscriptOutcome.Cancelled -> false
    }

    /**
     * The reason for a reply that arrived: null when it carried
     * text. A blank reply is a genuine empty result only when the
     * :stt side reported no failure stage of its own.
     */
    fun reasonForReply(text: String, failure: Int): AudioFallback? {
        if (text.isNotBlank()) return null
        return when (failure) {
            SttFailure.MODEL_LOAD_FAILED -> AudioFallback.STT_MODEL_LOAD_FAILED
            SttFailure.MEMORY_CRITICAL -> AudioFallback.MEMORY_CRITICAL
            SttFailure.DECODE_FAILED -> AudioFallback.STT_DECODE_ABORTED
            else -> AudioFallback.STT_EMPTY_RESULT
        }
    }
}

/**
 * What one transcription attempt in the :stt process produced
 * (see [SenseVoice]): a reply carries the text — blank when the
 * decode genuinely produced nothing — and the :stt side's failure
 * stage when it has one; the other cases never produce a reply at
 * all, so the client records them directly.
 */
sealed class TranscriptOutcome {
    /** A reply arrived: [text], and [failure], a [SttFailure] code. */
    data class Replied(val text: String, val failure: Int = SttFailure.NONE) : TranscriptOutcome()

    /** The bind to the :stt process failed. */
    object BindFailed : TranscriptOutcome()

    /** The request could not be sent, even after the send-level rebind retry. */
    object SendFailed : TranscriptOutcome()

    /** The reply never came: the wait timed out, or the process died mid-request. */
    object NoReply : TranscriptOutcome()

    /** The user started a newer turn over this decode; its result is discarded. */
    object Cancelled : TranscriptOutcome()
}

/**
 * Why a voice note went as audio although on-device transcription
 * was ON (see GadgetService's sendVoiceTurn and [SenseVoice]'s
 * failure record). The [text] is shown on the muse screen — and, in
 * the integrated build, in the dashboard's caption overlay — until
 * the next voice turn, so a note that the server then transcribes
 * (in English) is never a silent mystery: the user can see which
 * gate sent the audio instead. When the setting is OFF no reason is
 * recorded: audio is then the chosen mode, not a fallback.
 */
enum class AudioFallback(val text: String) {
    /** No SenseVoice model files on the device at all. */
    MODEL_ABSENT("文字起こしモデルがないため、音声で送信しました"),

    /** Model files present, but the verification stamp isn't valid (yet). */
    MODEL_UNVERIFIED("モデルの確認が終わっていないため、音声で送信しました"),

    /** Available memory under [SenseVoiceMemory.CRITICAL_AVAILABLE_BYTES] when the attempt was due. */
    MEMORY_CRITICAL("端末のメモリ不足のため、音声で送信しました"),

    /** A model download owns the device right now, so the attempt never started. */
    DOWNLOAD_ACTIVE("モデルをダウンロード中のため、音声で送信しました"),

    /** The bind to the :stt process failed (both attempts, when the first was retried). */
    STT_BIND_FAILED("文字起こしプロセスにつながらなかったため、音声で送信しました"),

    /** The recogniser could not be built inside :stt (the model files or the native load failed). */
    STT_MODEL_LOAD_FAILED("文字起こしモデルを読み込めなかったため、音声で送信しました"),

    /** The request was sent but no usable reply came back: the process died mid-request, the send failed, or the reply timed out. */
    STT_DECODE_ABORTED("文字起こしが途中で止まったため、音声で送信しました"),

    /** The decode ran to the end and genuinely produced nothing. */
    STT_EMPTY_RESULT("文字起こし結果が空だったため、音声で送信しました"),
}
