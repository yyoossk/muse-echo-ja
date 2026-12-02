package com.rusty.museecho.gadget

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The app's one shared per-second tick (round-5 lightweighting).
 *
 * Every screen that shows a clock used to run its own one-second
 * loop (rememberNow had three call sites, each with a private
 * boundary-aligned delay loop), and each loop woke its composition
 * separately. Now GadgetService drives this single flow — one loop,
 * aligned to the wall-clock second — and displays collect it: a new
 * value once a second, shared by every clock and countdown display
 * on screen at the time.
 *
 * The timer engine's own loop is deliberately NOT folded into this:
 * it is the thing that makes timers ring, its cadence is a
 * correctness property, and the countdown-voice reading already
 * rides it. What consolidated is the display side.
 */
object SecondTick {
    private val _nowMs = MutableStateFlow(System.currentTimeMillis())

    /** The current time, advanced once per wall-clock second by the driver in GadgetService. */
    val nowMs: StateFlow<Long> = _nowMs.asStateFlow()

    /** Publish a new reading (the driver's side; displays only collect). */
    fun advance(nowMs: Long) {
        _nowMs.value = nowMs
    }

    /**
     * How long to sleep so the next advance lands on the next
     * wall-clock second boundary: at an exact boundary this is a
     * full second (never zero — a zero delay would spin the driver).
     */
    fun delayToNextSecond(nowMs: Long): Long = 1000L - (nowMs % 1000L)
}
