package com.rusty.museecho.gadget

import kotlin.math.sqrt

/**
 * Loudness normalisation for the built-in voice (Setup option): MeloTTS
 * sentences come out at noticeably different levels — a quiet sentence
 * followed by a loud one makes the user reach for the volume. Each
 * sentence is pulled toward a running target level (an exponential
 * average of the sentences heard so far), by a gain clamped to
 * [MIN_GAIN]..[MAX_GAIN] so a single odd sentence can't pump the rest.
 * The first sentence of a reply only sets the target: there is nothing
 * to normalise it against yet. Pure math, kept separate for tests; the
 * playback loop in [NeuralVoice] owns the running target.
 */
object LoudnessNorm {
    const val MIN_GAIN = 0.5f
    const val MAX_GAIN = 2.0f

    /** How fast the running target follows new sentences (0..1). */
    const val ALPHA = 0.35

    private const val EPS = 1e-6

    /** Root-mean-square level of one chunk of samples (0 for silence). */
    fun rms(samples: FloatArray): Double {
        if (samples.isEmpty()) return 0.0
        var sum = 0.0
        for (s in samples) sum += s.toDouble() * s.toDouble()
        return sqrt(sum / samples.size)
    }

    /** RMS over a whole sentence's chunks, as if they were one buffer. */
    fun rms(chunks: List<FloatArray>): Double {
        var sum = 0.0
        var count = 0L
        for (chunk in chunks) {
            for (s in chunk) sum += s.toDouble() * s.toDouble()
            count += chunk.size
        }
        if (count == 0L) return 0.0
        return sqrt(sum / count)
    }

    /**
     * The gain that brings a sentence at [sentenceRms] to [targetRms],
     * clamped. Silence (or no target yet) gets 1.0: nothing to fix.
     */
    fun gainFor(sentenceRms: Double, targetRms: Double): Float {
        if (sentenceRms <= EPS || targetRms <= EPS) return 1.0f
        return (targetRms / sentenceRms).toFloat().coerceIn(MIN_GAIN, MAX_GAIN)
    }

    /** Fold one sentence's level into the running target. */
    fun nextTarget(current: Double, sentenceRms: Double): Double {
        if (sentenceRms <= EPS) return current
        if (current <= EPS) return sentenceRms
        return current * (1.0 - ALPHA) + sentenceRms * ALPHA
    }
}
