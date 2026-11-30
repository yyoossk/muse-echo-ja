package com.rusty.museecho.gadget

import kotlin.math.abs

/**
 * The weekly built-in-voice self-test: once a week the watchdog quietly
 * synthesises one fixed sentence with the neural engine — nothing is
 * played aloud — and checks the result is real speech-shaped audio. A
 * model that was half-copied, a runtime that stopped loading, or a pack
 * an update broke would otherwise only be discovered when a reply comes
 * out silent. The due-check and the health judgement are pure; the
 * synthesis itself lives in [NeuralVoice.selfTest].
 */
object VoiceSelfTest {
    const val INTERVAL_MS = 7 * 24 * 60 * 60_000L

    /** Short, covers several mora timings, and nobody ever hears it. */
    const val TEST_SENTENCE = "こんにちは。ミューズです。"

    /** Below these the "speech" is silence or a click, not a voice. */
    const val MIN_PEAK = 0.02f
    const val MIN_RMS = 0.005

    /** A test sentence must land between these lengths (seconds). */
    const val MIN_SECONDS = 0.3
    const val MAX_SECONDS = 15.0

    /**
     * Due when a pack is installed and a week has passed since the last
     * run. Never-run counts as due, so a fresh install is checked on the
     * first watchdog tick rather than a week later.
     */
    fun isDue(modelPresent: Boolean, lastMs: Long, nowMs: Long): Boolean {
        if (!modelPresent) return false
        if (lastMs <= 0L) return true
        return nowMs - lastMs >= INTERVAL_MS
    }

    /** True when [samples] look like a spoken sentence, not silence/garbage. */
    fun healthy(samples: FloatArray, sampleRate: Int): Boolean {
        if (samples.isEmpty() || sampleRate <= 0) return false
        val seconds = samples.size.toDouble() / sampleRate
        if (seconds < MIN_SECONDS || seconds > MAX_SECONDS) return false
        var peak = 0f
        var sum = 0.0
        for (s in samples) {
            val a = abs(s)
            if (a > peak) peak = a
            sum += s.toDouble() * s.toDouble()
        }
        if (peak < MIN_PEAK) return false
        return kotlin.math.sqrt(sum / samples.size) >= MIN_RMS
    }
}
