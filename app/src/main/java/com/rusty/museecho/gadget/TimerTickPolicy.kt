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
 *
 * Round 13 takes the screen-off case one step further: instead
 * of waking every [COARSE_CAP_MS] to re-check, the loop SUSPENDS
 * until the nearest deadline's fine window opens (see
 * [suspendMs]), woken early by the timer set changing or by a
 * screen/time signal (see [TickWake]). [delayMs] remains the
 * policy for the non-suspended cases — screen on, ringing, or a
 * deadline inside the fine window all still answer [FINE_MS].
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

    /** [suspendMs]'s answer when there is no deadline to wake for: sleep until a wake signal. */
    const val SUSPEND_INDEFINITE_MS = Long.MAX_VALUE

    /**
     * How long the tick may suspend outright (round-13
     * lightweighting), or null when it must not suspend.
     *
     * Suspension is the screen-off, nothing-ringing case taken to
     * its end: instead of the coarsened sleep's periodic re-checks,
     * the loop sleeps until the nearest deadline's fine window
     * opens — [nearestDueInMs] minus [FINE_WINDOW_MS] — and relies
     * on its early wakes (the timer set changing, a screen/time
     * signal; see [TickWake]) for everything sooner. With no
     * deadline at all the answer is [SUSPEND_INDEFINITE_MS]: only
     * a wake can end it, and the only work a wake could be for is
     * a timer that would arrive through the items flow anyway.
     *
     * Null — do not suspend — exactly where [delayMs] answers the
     * fine tick: screen on, ringing, or a deadline already inside
     * (or past) the fine window. The exactness property carries
     * over: a finite suspension plus [FINE_WINDOW_MS] never
     * exceeds the time to the deadline, so the loop is back on the
     * 1-second tick before the countdown-voice window and the ring
     * itself land on the same grid as always.
     */
    fun suspendMs(screenOff: Boolean, nearestDueInMs: Long?, ringing: Boolean): Long? {
        if (!screenOff || ringing) return null
        val due = nearestDueInMs ?: return SUSPEND_INDEFINITE_MS
        if (due <= FINE_WINDOW_MS) return null
        return due - FINE_WINDOW_MS
    }
}
