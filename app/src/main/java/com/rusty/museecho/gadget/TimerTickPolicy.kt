package com.rusty.museecho.gadget

/**
 * How long the timer loop may sleep between ticks (round-8
 * lightweighting).
 *
 * The loop used to wake every second around the clock — on a
 * wall-clock device that sits with its screen off most of the day,
 * nearly all of those wake-ups found nothing due and nothing to
 * say. The tick now coarsens while the screen is off and the
 * nearest deadline is far away, and returns to the exact 1-second
 * tick as a deadline approaches:
 *
 *  - Screen on, or anything ringing: always [FINE_MS] — the user
 *    is looking, or a ring is in progress.
 *  - A deadline within [FINE_WINDOW_MS]: [FINE_MS], so the
 *    countdown voice's last-seconds window and the ring itself
 *    are reached on the same 1-second grid as before.
 *  - Otherwise the sleep is the time to the nearest deadline,
 *    capped at [COARSE_CAP_MS] — NEVER longer than the deadline
 *    itself, so a timer still rings at its exact due moment; the
 *    cap only bounds how stale the loop's other checks (ringing
 *    state, countdown bookkeeping) can get, and the loop also
 *    wakes early when the timer set changes (see GadgetService).
 *
 * Pure and unit-tested; the exactness property — the returned
 * delay never exceeds the time to the nearest deadline — is
 * pinned by the tests.
 */
object TimerTickPolicy {
    /** The tick the loop has always run at, and still runs at near a deadline. */
    const val FINE_MS = 1_000L

    /** Deadlines this close (or closer) keep the fine tick. Covers the countdown voice's window. */
    const val FINE_WINDOW_MS = 15_000L

    /** The longest sleep while the screen is off and nothing is near. */
    const val COARSE_CAP_MS = 30_000L

    /**
     * The sleep until the next tick. [nearestDueInMs] is the time
     * until the nearest timer/alarm deadline (negative or null
     * when overdue/none); overdue counts as due NOW, so the tick
     * that fires it is never delayed.
     */
    fun delayMs(screenOff: Boolean, nearestDueInMs: Long?, ringing: Boolean): Long {
        if (!screenOff || ringing) return FINE_MS
        val due = nearestDueInMs ?: return COARSE_CAP_MS
        if (due <= FINE_WINDOW_MS) return FINE_MS
        return minOf(due, COARSE_CAP_MS)
    }

    /** Time until the nearest deadline in [dueAtMsList] from [nowMs]; null when the list is empty. */
    fun nearestDueInMs(dueAtMsList: List<Long>, nowMs: Long): Long? =
        dueAtMsList.minOrNull()?.let { it - nowMs }
}
