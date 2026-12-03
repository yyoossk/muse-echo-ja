package com.rusty.museecho.gadget

import java.io.File
import java.security.MessageDigest

/**
 * The fixed-phrase speech cache (round-7 lightweighting).
 *
 * A handful of things the app says are the same text every time —
 * today, exactly the timer countdown's spoken numbers
 * ([TimerCountdown.word]: 「三」「二」「一」 over a timer's last
 * seconds). Synthesising them live through the system TTS costs
 * an engine round-trip per number, in the middle of a countdown
 * that is counting seconds. For those exact strings only, the
 * first live synthesis is also captured to a cache file
 * (TextToSpeech.synthesizeToFile); later occurrences play the
 * file instead of synthesising again.
 *
 * The gate is an EXACT-MATCH allowlist ([PHRASES]) and nothing
 * else: conversation replies, timer labels, weather alerts, the
 * Setup voice sample — anything that is not character-for-
 * character one of these constants — is never cached and always
 * spoken live, so a cached file can never replay stale or
 * user-specific text, and a voice/rate change is never masked
 * for arbitrary speech. (The countdown numbers are deliberately
 * the whole list: they are the only spoken strings in the app
 * that are both fixed and frequent. The Setup sample is fixed
 * too but exists to audition the CURRENT voice, so caching it
 * would defeat it — it stays live on purpose.)
 *
 * A missing or failed cache file always falls back to live TTS:
 * the cache is an optimisation, never a dependency. The
 * allowlist/matching and file naming are pure and unit-tested;
 * [Speaker] owns the synthesis/playback wiring.
 */
object FixedPhraseSpeech {
    /** The exact strings that may be cached — [TimerCountdown]'s spoken numbers, nothing else. */
    val PHRASES: Set<String> = setOf(
        TimerCountdown.word(3),
        TimerCountdown.word(2),
        TimerCountdown.word(1),
    )

    /** The folder (inside the app cache) the synthesised files live in. */
    const val DIR_NAME = "fixed-speech"

    /** True when [text] is exactly one of the fixed phrases (after the caller's speech cleaning). */
    fun isFixed(text: String): Boolean = text in PHRASES

    /** The cache file's name for [text]: a hash, so the name is stable and filesystem-safe for any phrase. */
    fun fileNameFor(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(24) + ".wav"
    }

    /** The cache file for [text] under [cacheDir] (whether or not it exists yet). */
    fun fileFor(cacheDir: File, text: String): File = File(File(cacheDir, DIR_NAME), fileNameFor(text))

    /** The staging name a synthesis writes to first; renamed to [fileFor]'s name only when complete. */
    fun stagingFileFor(cacheDir: File, text: String): File =
        File(File(cacheDir, DIR_NAME), fileNameFor(text) + ".tmp")

    /** True when [file] is a finished cache file worth playing (exists, non-empty). */
    fun isPlayable(file: File?): Boolean = file != null && file.isFile && file.length() > 0L
}
