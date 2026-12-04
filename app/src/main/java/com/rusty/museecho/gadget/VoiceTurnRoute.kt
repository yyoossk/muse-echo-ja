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

    /** The attempt ran (or was blocked another way) and produced nothing. */
    TRANSCRIBE_FAILED("端末で文字起こしできなかったため、音声で送信しました"),
}
