package com.rusty.museecho.gadget

import java.util.Locale

/**
 * The speech-rate slider's range and labels. The Setup screen used to
 * offer four fixed steps (0.75 / 1.0 / 1.25 / 1.5); the slider keeps those
 * reachable but lets anything in between be picked. Rates are stored per
 * engine (see Prefs.ttsRateSystem / ttsRateBuiltin) — this object only
 * knows the shared range and how a value is shown. Pure logic,
 * unit-tested.
 */
object SpeechRate {
    const val MIN = 0.5f
    const val MAX = 2.0f

    /** Keep a stored or dragged rate inside the slider's range. */
    fun clamp(rate: Float): Float = rate.coerceIn(MIN, MAX)

    /** "1.0倍（普通）" / "1.25倍" / "0.75倍" — how the slider's value reads in Setup. */
    fun label(rate: Float): String {
        val r = clamp(rate)
        val base = String.format(Locale.US, "%.2f", r).trimEnd('0').trimEnd('.')
        return if (r == 1.0f) "${base}倍（普通）" else "${base}倍"
    }
}
