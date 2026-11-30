package com.rusty.museecho.gadget

/**
 * The pause between sentences while a reply is read aloud (Setup:
 * 「文の間の間」). Both speech engines honour it: the built-in voice writes
 * this much silence onto its track between sentences, and the system
 * engine gets a silent utterance queued between sentences. 0 keeps the
 * engines' own pacing, exactly as before the setting existed.
 */
object SentencePause {
    /** Longer pauses than this stop sounding like breathing room. */
    const val MAX_MS = 2_000

    fun clampMs(ms: Int): Int = ms.coerceIn(0, MAX_MS)

    /** Samples of silence for [pauseMs] at [sampleRate]; 0 when no pause. */
    fun silenceSamples(sampleRate: Int, pauseMs: Int): Int {
        if (sampleRate <= 0) return 0
        return (sampleRate.toLong() * clampMs(pauseMs) / 1_000L).toInt()
    }
}
