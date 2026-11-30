package com.rusty.museecho.gadget

/**
 * The built-in voice's speed-first mode, for slow devices (the Echo
 * Show 5's four A53 cores). What costs time in the VITS model is the
 * amount of audio to generate — the decoder runs per output frame — so
 * synthesizing at a faster speed produces a shorter waveform and
 * genuinely finishes sooner, both to first audio and overall. The
 * price is a more rushed voice: speed is traded for naturalness, which
 * is the honest quality/speed trade this engine offers (there is no
 * lower-precision model to switch to — see the batch-3 notes on the
 * failed int8 quantization). Pure logic, unit-tested.
 */
object BuiltinFastMode {
    /** How much faster than the picked rate fast mode synthesizes at. */
    const val SPEED_BOOST = 1.3f

    /** The speed to actually synthesize at: the user's rate, boosted in fast mode. */
    fun synthSpeed(userRate: Float, fast: Boolean): Float =
        SpeechRate.clamp(if (fast) userRate * SPEED_BOOST else userRate)
}
