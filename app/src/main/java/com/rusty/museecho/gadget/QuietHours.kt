package com.rusty.museecho.gadget

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

/**
 * Overnight quiet: no wake word, replies as captions only, the screen isn't
 * woken for Muse's own messages, and timers ring softly. Alarms still ring.
 * The window may wrap midnight (22:00 to 07:00). Saturdays and Sundays may
 * use their own window; a blank weekend start/end falls back to the weekday
 * one, field by field.
 */
object QuietHours {
    /**
     * Quiet hours are OFF unless the user turns them on. They used to default
     * on (22:00–07:00), which silenced the wake word at night on installs
     * whose owner never chose that — the user ordered the default removed
     * (2026-12-01). The key is only ever written by the settings toggle, so
     * installs that never touched it have no stored value and pick this
     * default up as-is; a deliberately stored value is left alone.
     */
    const val DEFAULT_ENABLED = false

    fun isQuiet(prefs: Prefs, now: LocalTime = LocalTime.now(), day: DayOfWeek = LocalDate.now().dayOfWeek): Boolean =
        System.currentTimeMillis() < prefs.quietUntil ||
            (System.currentTimeMillis() >= prefs.quietSkipUntil && prefs.quietEnabled &&
                isQuietAt(prefs.quietStart, prefs.quietEnd, prefs.quietStartWeekend, prefs.quietEndWeekend, day, now))

    /** Pure window choice, kept separate from [Prefs] so it stays unit-testable. */
    fun isQuietAt(
        weekdayStart: String,
        weekdayEnd: String,
        weekendStart: String,
        weekendEnd: String,
        day: DayOfWeek,
        now: LocalTime,
    ): Boolean {
        val weekend = day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY
        val start = if (weekend && weekendStart.isNotBlank()) weekendStart else weekdayStart
        val end = if (weekend && weekendEnd.isNotBlank()) weekendEnd else weekdayEnd
        return inWindow(start, end, now)
    }

    fun inWindow(start: String, end: String, now: LocalTime): Boolean {
        val s = parse(start) ?: return false
        val e = parse(end) ?: return false
        return if (s <= e) now >= s && now < e else now >= s || now < e
    }

    fun parse(text: String): LocalTime? = runCatching { LocalTime.parse(text.trim().padStart(5, '0')) }.getOrNull()
}
