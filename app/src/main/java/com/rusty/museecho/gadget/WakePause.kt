package com.rusty.museecho.gadget

/**
 * Wake-word pause: from Setup, stop listening for a while (a meeting, a
 * film) and have it come back on its own. Only the deadline is stored
 * (Prefs.wakePauseUntil); [GadgetService.applyWakeWord] refuses to start
 * the listener while the deadline is in the future, and the watchdog's
 * wake-word self-healing restarts it within a minute of the deadline
 * passing — so no timer of its own is needed here. Pure time math, kept
 * separate so it can be unit-tested.
 */
object WakePause {
    /** The pause lengths Setup offers, in minutes. */
    val DURATIONS_MIN = listOf(30, 60, 120)

    /** The deadline for a pause of [minutes] starting at [nowMs]; 0 (never) for a non-positive length. */
    fun untilFrom(nowMs: Long, minutes: Int): Long =
        if (minutes <= 0) 0L else nowMs + minutes * 60_000L

    fun isActive(untilMs: Long, nowMs: Long): Boolean = untilMs > nowMs

    /** Whole minutes left, rounded up so "あと1分" shows until it really ends. */
    fun remainingMinutes(untilMs: Long, nowMs: Long): Int {
        val left = untilMs - nowMs
        if (left <= 0) return 0
        return ((left + 59_999L) / 60_000L).toInt()
    }

    /** "あと約○分" while paused; empty once the pause is over. */
    fun remainingText(untilMs: Long, nowMs: Long): String {
        val m = remainingMinutes(untilMs, nowMs)
        return if (m <= 0) "" else "あと約${m}分"
    }
}
