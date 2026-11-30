package com.rusty.museecho.gadget

/**
 * A gentle clarity emphasis for the built-in voice's playback (Setup
 * option): an unsharp filter that adds back a fraction of the
 * high-frequency part of the signal (the difference between the sample
 * and its one-pole low-pass), which is where consonants live. MeloTTS
 * can sound muffled on the Echo's small speaker; this lifts the
 * presence band a little without touching the pitch or the words.
 *
 * Stateful across the chunks of one sentence (the low-pass carries
 * over), so [NeuralVoice] makes one instance per sentence. The output
 * is hard-clipped to the valid range, like the volume boost.
 */
class ClarityFilter(
    private val amount: Float = DEFAULT_AMOUNT,
    private val alpha: Float = 0.2f,
) {
    private var low = 0f

    /** Emphasise [samples] in place of a copy; amount 0 returns the input. */
    fun process(samples: FloatArray): FloatArray {
        if (amount <= 0f) return samples
        val out = FloatArray(samples.size)
        for (i in samples.indices) {
            val x = samples[i]
            low += alpha * (x - low)
            out[i] = (x + amount * (x - low)).coerceIn(-1f, 1f)
        }
        return out
    }

    companion object {
        /** How much of the high-frequency part to add back (0.6 ≈ mild). */
        const val DEFAULT_AMOUNT = 0.6f
    }
}
