package com.rusty.museecho.update

import com.rusty.museecho.gadget.QuietHours
import java.time.LocalTime

/**
 * The update-check window (Setup option): the automatic GitHub update
 * check runs only inside a daily window the user picks — an update
 * prompt appearing in the middle of the night helps nobody. The window
 * may wrap midnight, like quiet hours. The manual "更新を確認" in Setup
 * is never gated: asking explicitly always checks. Pure, for tests.
 */
object UpdateWindow {
    fun isAllowed(enabled: Boolean, start: String, end: String, now: LocalTime): Boolean {
        if (!enabled) return true
        val s = QuietHours.parse(start) ?: return true // a broken field never blocks updates
        val e = QuietHours.parse(end) ?: return true
        if (s == e) return true // start == end reads as "all day"
        return QuietHours.inWindow(start, end, now)
    }
}
