package com.rusty.museecho.gadget

import java.util.concurrent.atomic.AtomicBoolean

/**
 * The small "thinking" cue played while Muse is composing a reply (after
 * the Echo has listened and sent, before the first words come back).
 *
 * It has its OWN setting ([DEFAULT_ON], on unless the user turns it off):
 * it used to follow the UI-sounds setting, whose default is off, so on a
 * fresh install the cue the user asked for could never be heard. Quiet
 * hours still silence it. Pure logic, unit-tested.
 */
object ThinkingCue {
    /** Fresh installs have the cue ON: this constant is the Prefs default. */
    const val DEFAULT_ON = true

    /** Play the cue only when its own setting is on and it isn't quiet hours. */
    fun shouldPlay(enabled: Boolean, quiet: Boolean): Boolean = enabled && !quiet
}

/**
 * One cue per wait: the cue is fired from the point where the talk state
 * enters WAITING (so a brief WAITING can't be conflated away before a
 * state collector sees it) and, as a backstop, from a collector on the
 * talk state. This gate lets the first caller through and blocks the
 * other until [reset] runs when the state leaves WAITING.
 */
class ThinkingCueGate {
    private val fired = AtomicBoolean(false)

    /** True exactly once until [reset]: the caller that gets true plays the cue. */
    fun tryFire(): Boolean = fired.compareAndSet(false, true)

    /** Re-arm for the next wait. */
    fun reset() {
        fired.set(false)
    }
}
