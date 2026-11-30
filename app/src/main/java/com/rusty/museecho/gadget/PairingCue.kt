package com.rusty.museecho.gadget

/**
 * The chime played when pairing completes. Like the other adopted cue
 * sounds it has its OWN setting ([DEFAULT_ON], on unless the user turns
 * it off) rather than depending on any other sound setting, and quiet
 * hours still silence it. Pure logic, unit-tested.
 */
object PairingCue {
    /** Fresh installs have the cue ON: this constant is the Prefs default. */
    const val DEFAULT_ON = true

    /** Play the chime only when its own setting is on and it isn't quiet hours. */
    fun shouldPlay(enabled: Boolean, quiet: Boolean): Boolean = enabled && !quiet
}
