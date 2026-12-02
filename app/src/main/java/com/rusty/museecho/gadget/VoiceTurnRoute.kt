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
}
