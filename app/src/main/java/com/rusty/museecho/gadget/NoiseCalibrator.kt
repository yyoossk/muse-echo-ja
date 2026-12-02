package com.rusty.museecho.gadget

import kotlin.math.sqrt

/**
 * Per-device silence calibration for the transcription trim
 * (round-3 lightweighting).
 *
 * [VoiceTrim]'s speech threshold used to be one fixed floor
 * ([VoiceTrim.SPEECH_RMS_MIN]) for every device and every room.
 * That floor is a compromise: low enough not to clip soft speech
 * in a quiet room, which means in a noisy room the room tone
 * itself (fans, a TV in the next room, traffic) sits *above* the
 * floor, counts as speech, and the trim keeps the whole note —
 * the recogniser decodes minutes of room tone.
 *
 * This calibrator derives the floor from the room the device is
 * actually in: the ambient level it hears (the wake listener's
 * learned noise floor, or the RMS of a note's leading pre-speech
 * frames). The calibrated floor is the ambient level scaled by
 * [AMBIENT_MULTIPLIER], clamped to [[MIN_FLOOR], [MAX_FLOOR]]:
 *
 *  - In a quiet room the floor drops toward [MIN_FLOOR]: room tone
 *    (far below it) is still cut exactly as before, but soft
 *    speech — trailing syllables quieter than the old fixed
 *    floor — is no longer clipped off the words.
 *  - In a noisy room the floor rises above the room tone (up to
 *    [MAX_FLOOR]): the tone stops passing as speech and the trim
 *    cuts it again, which is where the decode time comes back.
 *
 * The peak-relative part of the threshold ([VoiceTrim.PEAK_RATIO])
 * is untouched and still applies on top. Pure and unit-tested.
 */
object NoiseCalibrator {
    /** The calibrated floor never drops below this RMS: ADC noise and dither must never count as speech. */
    const val MIN_FLOOR = 60.0

    /** The calibrated floor never rises above this RMS: speech in even a loud room must survive. */
    const val MAX_FLOOR = 480.0

    /** Room tone sits at the ambient level; speech the trim should keep sits well clear of it. */
    const val AMBIENT_MULTIPLIER = 2.0

    /**
     * The speech floor for a room whose ambient level is [ambientRms]
     * (an RMS in the same 16-bit scale as [VoiceTrim]'s frames). A
     * non-positive or non-finite ambient reading means "unknown":
     * the old fixed floor applies.
     */
    fun speechFloor(ambientRms: Double): Double {
        if (!ambientRms.isFinite() || ambientRms <= 0.0) return VoiceTrim.SPEECH_RMS_MIN
        return (ambientRms * AMBIENT_MULTIPLIER).coerceIn(MIN_FLOOR, MAX_FLOOR)
    }

    /**
     * The ambient level of a note's leading frames: the RMS of the
     * frames before the first loud one, or of the whole note when
     * nothing in it is loud (a note of pure room tone). [frameRms]
     * is the per-frame energy map the recorder already measures.
     * "Loud" is judged against the fixed floor — a frame at speech
     * level ends the ambient run.
     */
    fun ambientOf(frameRms: DoubleArray): Double {
        if (frameRms.isEmpty()) return 0.0
        var sumSq = 0.0
        var n = 0
        for (rms in frameRms) {
            if (rms >= VoiceTrim.SPEECH_RMS_MIN) break
            sumSq += rms * rms
            n++
        }
        if (n == 0) return 0.0
        return sqrt(sumSq / n)
    }
}
