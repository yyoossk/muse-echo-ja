package com.rusty.museecho.gadget

/**
 * The weekly auto-restart (Setup option): a long-running kiosk app picks
 * up small leaks and stale connections, so once a week — and only during
 * quiet hours, when a two-second relaunch disturbs no one — the app
 * restarts itself. The due-check is pure for tests; the watchdog owns the
 * baseline (the first tick with the option on just starts the week, so
 * switching it on never restarts the app on the spot).
 */
object WeeklyRestart {
    const val INTERVAL_MS = 7 * 24 * 60 * 60_000L

    fun isDue(enabled: Boolean, lastMs: Long, nowMs: Long, quietNow: Boolean): Boolean {
        if (!enabled || !quietNow) return false
        if (lastMs <= 0L) return false // no baseline yet: the week starts now
        return nowMs - lastMs >= INTERVAL_MS
    }
}
