package com.rusty.museecho.gadget

/**
 * The small "thinking" cue played while Muse is composing a reply (after
 * the Echo has listened and sent, before the first words come back). It is
 * a UI sound, so it follows the same rules as the other UI sounds: only
 * when the UI-sounds setting is on, and never during quiet hours. Pure
 * logic, unit-tested.
 */
object ThinkingCue {
    /** Play the cue only when UI sounds are on and it isn't quiet hours. */
    fun shouldPlay(uiSounds: Boolean, quiet: Boolean): Boolean = uiSounds && !quiet
}
