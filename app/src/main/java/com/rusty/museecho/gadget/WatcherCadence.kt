package com.rusty.museecho.gadget

/**
 * The native watchers' polling cadences (round-6 lightweighting).
 *
 * Rounds 3–5 lengthened the dashboard page's loops; the service's
 * own watchers kept their original intervals. The non-urgent ones
 * are longer now — what they watch (a server's status, a desktop's
 * or laptop's state, new photos for the frame) changes on a scale
 * of minutes, and each poll is a network round trip or a disk scan
 * the Echo pays for around the clock:
 *
 *  - server status: 3 min → 5 min
 *  - desktop state: 2 min → 4 min
 *  - laptop state: 120 s → 4 min
 *  - photo frame: 60 s → 3 min
 *  - TV, idle: 120 s → 180 s (while playing it stays 60 s: the
 *    playing flag narrows the wake grammar and drives reactions)
 *  - presence: stays 60 s — it greets people as they arrive, and
 *    a greeting minutes late is a greeting missed.
 *
 * Timers, alarms, the weather the user sees and the wake path are
 * not watchers and are not touched.
 *
 * Quiet hours (the same round): while quiet hours are active the
 * watchers pause their work entirely — each loop wakes only on
 * [QUIET_POLL_MS] to re-check, which is the rhythm the service's
 * watchdog already keeps at night, so pausing adds no new wakeups,
 * only skipped work. [delayFor] is the one place that decision is
 * made, and it is unit-tested.
 */
object WatcherCadence {
    const val SERVER_MS = 5 * 60_000L
    const val DESKTOP_MS = 4 * 60_000L
    const val LAPTOP_MS = 4 * 60_000L
    const val FRAME_MS = 3 * 60_000L
    const val TV_PLAYING_MS = 60_000L
    const val TV_IDLE_MS = 180_000L
    const val PRESENCE_MS = 60_000L

    /** While quiet hours last, a paused watcher re-checks at most this often. */
    const val QUIET_POLL_MS = 60_000L

    /**
     * The earliest a watcher's FIRST check may run after startup
     * (round-11 lightweighting): the first screen must be displayed
     * before any watcher spends CPU/network on its first poll.
     * Round 5's PeriodicStagger already spreads the first runs, but
     * a stagger offset can land within milliseconds of startup;
     * [firstDelayMs] floors every watcher's first delay at this
     * short, bounded value. Cadences after the first check are
     * unchanged.
     */
    const val FIRST_CHECK_MIN_MS = 10_000L

    /** A watcher's first delay: its stagger offset, floored at [FIRST_CHECK_MIN_MS]. */
    fun firstDelayMs(staggerMs: Long): Long = maxOf(staggerMs, FIRST_CHECK_MIN_MS)

    /** The delay a watcher takes: its normal cadence, or the quiet-hours re-check while quiet. */
    fun delayFor(quiet: Boolean, normalMs: Long): Long =
        if (quiet) minOf(normalMs, QUIET_POLL_MS) else normalMs

    /**
     * The delay from [nowMs] to the next tick of the shared
     * schedule grid for a watcher with cadence [cadenceMs]
     * (round-10 lightweighting): the grid is the wall-clock epoch
     * divided into [cadenceMs] slots, and every watcher with the
     * same cadence lands on the same slot boundaries — so the
     * 4-minute desktop and laptop polls (and the 1-minute presence
     * poll's every fourth tick, and so on) wake the device
     * together and batch, instead of each loop keeping its own
     * private phase from whenever it happened to start. Only the
     * PHASE aligns: each watcher's cadence length is unchanged,
     * and a watcher whose work overruns a boundary simply takes
     * the next one (the delay is always in (0, cadenceMs], never
     * zero — a zero would spin the loop). Round 5's PeriodicStagger
     * still spreads the loops' FIRST runs at startup; from the
     * first aligned delay on, they share the grid.
     */
    fun alignedDelay(nowMs: Long, cadenceMs: Long): Long {
        if (cadenceMs <= 0L) return 0L
        val into = ((nowMs % cadenceMs) + cadenceMs) % cadenceMs
        return cadenceMs - into
    }

    /** The grid-aligned delay for a watcher's normal cadence, or the quiet-hours re-check while quiet. */
    fun alignedDelayFor(quiet: Boolean, nowMs: Long, normalMs: Long): Long =
        if (quiet) minOf(normalMs, QUIET_POLL_MS) else alignedDelay(nowMs, normalMs)
}
