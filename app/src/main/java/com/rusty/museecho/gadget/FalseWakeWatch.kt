package com.rusty.museecho.gadget

/**
 * False-wake watching: a wake that nobody speaks after (the hands-free
 * listening times out with no voice at all) is most likely the TV or a
 * conversation tripping the phrase. One happens to everyone; a run of
 * them in a short window means the sensitivity is too eager for the
 * room. This watches for that run and decides when to *suggest* a
 * stricter sensitivity — a suggestion only, on screen and in the log;
 * the setting itself is never changed behind the user's back. The
 * bookkeeping (what counts as a no-speech wake) lives in GadgetService;
 * everything here is pure, including the Prefs encoding.
 */
object FalseWakeWatch {
    /** No-speech wakes are counted inside this window. */
    const val WINDOW_MS = 10 * 60_000L

    /** This many inside the window is a run worth mentioning. */
    const val THRESHOLD = 3

    /** After a suggestion, stay quiet at least this long. */
    const val SUGGEST_COOLDOWN_MS = 60 * 60_000L

    /** Record one no-speech wake at [nowMs]; returns the pruned list to store. */
    fun record(events: List<Long>, nowMs: Long): List<Long> =
        (events + nowMs).filter { nowMs - it <= WINDOW_MS }

    fun countInWindow(events: List<Long>, nowMs: Long): Int =
        events.count { nowMs - it <= WINDOW_MS }

    /** One step stricter (toward [WakeWord.Sensitivity.LOW]). */
    fun stricter(s: WakeWord.Sensitivity): WakeWord.Sensitivity = when (s) {
        WakeWord.Sensitivity.HIGH -> WakeWord.Sensitivity.MEDIUM
        WakeWord.Sensitivity.MEDIUM -> WakeWord.Sensitivity.LOW
        WakeWord.Sensitivity.LOW -> WakeWord.Sensitivity.LOW
    }

    /**
     * Suggest when a run of [THRESHOLD] no-speech wakes sits inside the
     * window, the current sensitivity isn't already the strictest, and
     * the last suggestion (if any) is past the cooldown.
     */
    fun shouldSuggest(
        events: List<Long>,
        sensitivity: WakeWord.Sensitivity,
        lastSuggestedMs: Long,
        nowMs: Long,
    ): Boolean {
        if (sensitivity == WakeWord.Sensitivity.LOW) return false
        if (lastSuggestedMs > 0L && nowMs - lastSuggestedMs < SUGGEST_COOLDOWN_MS) return false
        return countInWindow(events, nowMs) >= THRESHOLD
    }

    /** The Prefs encoding: comma-separated epoch ms, oldest first. */
    fun encode(events: List<Long>): String = events.joinToString(",")

    fun decode(text: String?): List<Long> =
        text?.split(',')?.mapNotNull { it.trim().toLongOrNull() } ?: emptyList()
}
