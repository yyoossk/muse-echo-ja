package com.rusty.museecho.gadget

/**
 * The voice countdown at the end of a timer — 「三、二、一」 over the
 * last three seconds, so the ring doesn't arrive out of nowhere. The
 * service ticks about once a second but its loop drifts, so this works
 * from the remaining time itself rather than counting ticks: each
 * number is offered at most once per timer and the count only ever
 * goes down (a late tick may land on 2 having missed 3; it says 2, it
 * never repeats or goes back up). Pure logic, unit-tested.
 */
class TimerCountdown {
    private val announced = mutableMapOf<String, Int>()

    /**
     * The number to say now for the timer [id] due at [dueAtMs], or null
     * when there is nothing to say (too early, already said, or past).
     */
    fun next(id: String, dueAtMs: Long, nowMs: Long): Int? {
        val leftMs = dueAtMs - nowMs
        if (leftMs <= 0) {
            announced.remove(id)
            return null
        }
        val left = ((leftMs + 999) / 1000).toInt()
        if (left > LAST) {
            announced.remove(id)
            return null
        }
        val last = announced[id]
        if (last != null && left >= last) return null
        announced[id] = left
        return left
    }

    /** Drop state for timers that no longer exist (cancelled ones). */
    fun retainOnly(ids: Set<String>) {
        announced.keys.retainAll(ids)
    }

    companion object {
        /** The countdown covers this many final seconds. */
        const val LAST = 3

        /** How a counted number is spoken (kanji, so both speech engines read it as a number). */
        fun word(n: Int): String = when (n) {
            3 -> "三"
            2 -> "二"
            1 -> "一"
            else -> n.toString()
        }
    }
}
