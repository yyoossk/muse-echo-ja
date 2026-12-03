package com.rusty.museecho.gadget

/**
 * Whether a watcher's cached result is fresh enough for a screen
 * to show instead of refetching (round-8 lightweighting).
 *
 * The watchers already keep their latest results in memory
 * ([WatchState]) and the screens read them — but a screen that
 * ALSO polls on its own cadence used to refetch the moment it
 * opened, even when the watcher had fetched seconds earlier
 * (the homelab screen was the one case left). A screen now skips
 * its opening fetch while the cached value is younger than the
 * screen's own poll cadence: the data on screen is never older
 * than what the screen's own polling would have produced anyway,
 * and the fetch it saves is the one that used to fire on every
 * single visit.
 *
 * Pure and unit-tested.
 */
object WatcherFreshness {
    /** True when a value fetched at [fetchedAtMs] is still fresh at [nowMs] for a [windowMs] cadence. */
    fun isFresh(fetchedAtMs: Long, nowMs: Long, windowMs: Long): Boolean =
        fetchedAtMs > 0L && nowMs - fetchedAtMs < windowMs
}
