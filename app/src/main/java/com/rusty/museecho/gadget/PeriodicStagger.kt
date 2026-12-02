package com.rusty.museecho.gadget

/**
 * Phase offsets for the periodic watchers (round-5 lightweighting).
 *
 * The service's background loops were nearly all started in the same
 * breath at startup, so their periods kept landing on the same
 * minutes ever after: the TV poll, the server poll, the weather
 * fetch, the housekeeping pass and the rest woke the CPU (and the
 * network) in one clump and then all slept together. Each loop now
 * waits a deterministic offset — a stable hash of its name spread
 * over its own period window — before its first iteration, which
 * phases the set of them apart permanently. Nothing's period or
 * total rate changes; only the alignment does. Loops whose timing
 * the user can feel (the watchdog's revival checks, the timer
 * engine) are not staggered.
 *
 * Pure and deterministic across runs (String.hashCode is specified),
 * so the spread is testable and identical on every boot.
 */
object PeriodicStagger {
    /**
     * The initial delay for the loop called [key] with a period
     * window of [windowMs]: a value in [0, windowMs), stable for a
     * given key. A non-positive window means no stagger.
     */
    fun offsetMs(key: String, windowMs: Long): Long {
        if (windowMs <= 0L) return 0L
        val h = key.hashCode().toLong()
        return ((h % windowMs) + windowMs) % windowMs
    }
}
