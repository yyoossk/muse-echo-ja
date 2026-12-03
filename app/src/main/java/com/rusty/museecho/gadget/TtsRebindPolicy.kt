package com.rusty.museecho.gadget

/**
 * When a dead TTS engine earns a rebind (round-9 lightweighting).
 *
 * [Speaker] holds one TextToSpeech for its lifetime; if the engine
 * process dies mid-life, every speak call returns ERROR forever and
 * the app stays captions-only until restart. The queue path now
 * rebinds ONCE and retries the queue ONCE when a queue attempt
 * fails wholesale. The retry is bounded by [alreadyRetried]: an
 * engine that is simply absent fails the retry too, and the reply
 * falls back to captions exactly as before — no rebind loop.
 *
 * The result value mirrors android.speech.tts.TextToSpeech.ERROR
 * (-1) as a literal so the policy stays plain-JVM testable (the
 * codebase convention, see [MemoryStages]).
 */
object TtsRebindPolicy {
    /** android.speech.tts.TextToSpeech.ERROR, mirrored as a literal. */
    const val TTS_ERROR = -1

    /** True when a wholesale speak failure should rebind the engine and retry once. */
    fun shouldRebind(alreadyRetried: Boolean, speakResult: Int): Boolean =
        !alreadyRetried && speakResult == TTS_ERROR
}
