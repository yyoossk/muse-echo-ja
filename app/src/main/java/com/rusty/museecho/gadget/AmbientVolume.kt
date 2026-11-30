package com.rusty.museecho.gadget

import kotlin.math.ln

/**
 * How loud speech should play, given how noisy the room is: the wake-word
 * listener's learned noise floor (RMS of the microphone input) mapped to
 * a playback factor. A quiet room gets 0.7 (no need to shout), a loud
 * room 1.0 (the full current volume). The factor never exceeds 1.0: this
 * feature turns speech *down* in quiet rooms, it doesn't turn the device
 * volume up beyond what the user set. Pure, unit-tested.
 */
object AmbientVolume {
    const val QUIET_RMS = 80.0
    const val LOUD_RMS = 1_500.0
    const val MIN_FACTOR = 0.7f
    const val MAX_FACTOR = 1.0f

    fun factor(noiseFloorRms: Double): Float {
        if (noiseFloorRms <= QUIET_RMS) return MIN_FACTOR
        if (noiseFloorRms >= LOUD_RMS) return MAX_FACTOR
        val t = ln(noiseFloorRms / QUIET_RMS) / ln(LOUD_RMS / QUIET_RMS)
        return (MIN_FACTOR + (MAX_FACTOR - MIN_FACTOR) * t).toFloat()
    }
}
