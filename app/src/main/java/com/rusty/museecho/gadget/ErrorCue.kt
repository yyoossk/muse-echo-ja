package com.rusty.museecho.gadget

/**
 * The small cue played when an error is recorded, so a problem is heard
 * as well as logged. It has its OWN setting ([DEFAULT_ON], on unless the
 * user turns it off): it used to follow the UI-sounds setting, whose
 * default is off, so on a fresh install it could never be heard. Quiet
 * hours still silence it. On top of that it plays at most once a
 * minute — a burst of errors (a watchdog retrying, a model failing over
 * and over) must not turn into a beeping fit. Pure logic, unit-tested.
 */
class ErrorCue(private val minGapMs: Long = MIN_GAP_MS) {
    private var lastPlayedMs = 0L

    /** True (once) when the cue may play now; a true answer also starts the gap. */
    @Synchronized
    fun shouldPlay(nowMs: Long, enabled: Boolean, quiet: Boolean): Boolean {
        if (!ThinkingCue.shouldPlay(enabled, quiet)) return false
        if (lastPlayedMs != 0L && nowMs - lastPlayedMs < minGapMs) return false
        lastPlayedMs = nowMs
        return true
    }

    companion object {
        /** Fresh installs have the cue ON: this constant is the Prefs default. */
        const val DEFAULT_ON = true

        const val MIN_GAP_MS = 60_000L
    }
}
