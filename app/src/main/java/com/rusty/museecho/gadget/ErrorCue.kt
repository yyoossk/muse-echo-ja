package com.rusty.museecho.gadget

/**
 * The small cue played when an error is recorded, so a problem is heard
 * as well as logged. It is a UI sound, so it follows the same rules as
 * the other UI sounds (see [ThinkingCue]): only when the UI-sounds
 * setting is on, and never during quiet hours. On top of that it plays
 * at most once a minute — a burst of errors (a watchdog retrying, a
 * model failing over and over) must not turn into a beeping fit. Pure
 * logic, unit-tested.
 */
class ErrorCue(private val minGapMs: Long = MIN_GAP_MS) {
    private var lastPlayedMs = 0L

    /** True (once) when the cue may play now; a true answer also starts the gap. */
    @Synchronized
    fun shouldPlay(nowMs: Long, uiSounds: Boolean, quiet: Boolean): Boolean {
        if (!ThinkingCue.shouldPlay(uiSounds, quiet)) return false
        if (lastPlayedMs != 0L && nowMs - lastPlayedMs < minGapMs) return false
        lastPlayedMs = nowMs
        return true
    }

    companion object {
        const val MIN_GAP_MS = 60_000L
    }
}
