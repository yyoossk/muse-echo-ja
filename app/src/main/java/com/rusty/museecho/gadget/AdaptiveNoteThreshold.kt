package com.rusty.museecho.gadget

import kotlin.math.roundToInt

/**
 * The learned one-shot/streaming boundary for [ShortNoteGate]
 * (round-7 lightweighting).
 *
 * Round 6 fixed the gate's threshold at ~5 s of speech: shorter
 * notes decode one-shot, longer ones stream. Whether 5 s is the
 * right split depends on how fast THIS device actually decodes —
 * the quantity the app can measure, as the real-time factor (RTF:
 * decode seconds per audio second) of the one-shot decodes it
 * already runs. A fast device (low RTF) finishes a one-shot decode
 * so quickly that streaming's IPC and staging buy nothing until
 * the note is long, so the boundary should rise; a slow device
 * should start streaming early, while the user is still talking,
 * so the boundary should fall.
 *
 * [targetSeconds] is that judgement in one line: at the reference
 * RTF the boundary is the round-6 default (5 s), and it scales
 * inversely with the measured RTF. [updatedThreshold] walks the
 * stored threshold a quarter of the way toward the target on each
 * measured decode (a rolling average — one odd decode never
 * swings it), and every value is clamped to
 * [[MIN_SECONDS], [MAX_SECONDS]] of speech, in the gate's byte
 * units, so learning can never push the boundary anywhere the
 * fixed default's neighbours wouldn't be safe. The caller
 * persists the result (Prefs) and builds the next note's gate
 * with it. Pure and unit-tested.
 */
object AdaptiveNoteThreshold {
    /** PCM 16 kHz / 16-bit / mono: the gate's byte units, per second of speech. */
    const val BYTES_PER_SECOND = 32_000

    /** The boundary never learns below 2 s of speech: streaming's fixed costs need a shorter note than that to lose. */
    const val MIN_SECONDS = 2.0

    /** …and never above 10 s: past that, a one-shot decode's wait is user-visible whatever the RTF. */
    const val MAX_SECONDS = 10.0

    /** The RTF at which the boundary is the round-6 default: decode at half real time. */
    const val REFERENCE_RTF = 0.5

    /** The round-6 default boundary, in seconds of speech. */
    const val DEFAULT_SECONDS = ShortNoteGate.THRESHOLD_BYTES / BYTES_PER_SECOND

    const val MIN_BYTES = 64_000 // MIN_SECONDS of speech
    const val MAX_BYTES = 320_000 // MAX_SECONDS of speech

    /** The boundary in the gate's byte units for a note length of [seconds] seconds, clamped to the safe range. */
    fun bytesForSeconds(seconds: Double): Int =
        (seconds * BYTES_PER_SECOND).roundToInt().coerceIn(MIN_BYTES, MAX_BYTES)

    /**
     * The boundary (seconds of speech) a device decoding at
     * [rtf] should use. A non-positive or non-finite RTF means
     * "no measurement": the default applies.
     */
    fun targetSeconds(rtf: Double): Double {
        if (!rtf.isFinite() || rtf <= 0.0) return DEFAULT_SECONDS.toDouble()
        return (DEFAULT_SECONDS * REFERENCE_RTF / rtf).coerceIn(MIN_SECONDS, MAX_SECONDS)
    }

    /**
     * One learning step: [currentBytes] moved a quarter of the way
     * toward the target for the decode just measured at [rtf],
     * clamped to the safe byte range. Feeding the result back in
     * on every decode is the rolling average.
     */
    fun updatedThreshold(currentBytes: Int, rtf: Double): Int {
        val target = targetSeconds(rtf) * BYTES_PER_SECOND
        val current = currentBytes.coerceIn(MIN_BYTES, MAX_BYTES).toDouble()
        return (current + (target - current) * 0.25).roundToInt().coerceIn(MIN_BYTES, MAX_BYTES)
    }

    /** The RTF of a decode that took [decodeMs] for [pcmBytes] of 16 kHz PCM16 audio. */
    fun rtfOf(pcmBytes: Int, decodeMs: Long): Double {
        if (pcmBytes <= 0 || decodeMs <= 0) return 0.0
        val audioSeconds = pcmBytes.toDouble() / BYTES_PER_SECOND
        return (decodeMs / 1000.0) / audioSeconds
    }
}
