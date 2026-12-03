package com.rusty.museecho.gadget

import kotlin.math.ln

/**
 * The wake-phrase acceptance threshold, following the room
 * (round-6 lightweighting).
 *
 * The wake listener learns the room's ambient noise floor while it
 * listens (see WakeWord). Until now the confidence a Vosk detection
 * needed to be accepted came only from the user's sensitivity
 * setting — the same bar in a silent room at night and next to a
 * running television. This maps the calibrated floor to the bar: a
 * noisier room raises the required confidence (fewer false wakes),
 * a quieter room lowers it (easier to wake), each within a small
 * range and the result clamped to safe bounds. The mapping is
 * logarithmic because RMS perception is; the reference point is
 * the listener's own default floor, where the bar is exactly the
 * sensitivity's.
 *
 * Pure and unit-tested. Detection itself (Vosk) is untouched —
 * this only adjusts the app's acceptance of a detection.
 */
object WakeAcceptance {

    /** The listener's default noise floor: at this ambient level the bar is unchanged. */
    const val REFERENCE_RMS = 60.0

    /** The floor's own clamp range in WakeWord (its learned floor never leaves it). */
    const val FLOOR_MIN_RMS = 5.0
    const val FLOOR_MAX_RMS = 2000.0

    /** How far the bar may move from the sensitivity's own value. */
    const val MAX_BOOST = 0.08
    const val MAX_RELIEF = 0.05

    /** The bar never leaves this range, whatever the inputs. */
    const val MIN_CONFIDENCE = 0.50
    const val MAX_CONFIDENCE = 0.99

    /**
     * The confidence a detection must reach when the sensitivity's
     * own bar is [minConf] and the calibrated ambient floor is
     * [ambientRms].
     */
    fun requiredConfidence(minConf: Double, ambientRms: Double): Double {
        val ambient = ambientRms.coerceIn(FLOOR_MIN_RMS, FLOOR_MAX_RMS)
        val adjusted = when {
            ambient > REFERENCE_RMS ->
                minConf + MAX_BOOST * (ln(ambient / REFERENCE_RMS) / ln(FLOOR_MAX_RMS / REFERENCE_RMS))
            ambient < REFERENCE_RMS ->
                minConf - MAX_RELIEF * (ln(REFERENCE_RMS / ambient) / ln(REFERENCE_RMS / FLOOR_MIN_RMS))
            else -> minConf
        }
        return adjusted.coerceIn(MIN_CONFIDENCE, MAX_CONFIDENCE)
    }
}
