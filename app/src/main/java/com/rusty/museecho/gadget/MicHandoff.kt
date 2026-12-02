package com.rusty.museecho.gadget

/**
 * A one-slot parking place with a freshness bound (round-5
 * lightweighting): the wake listener parks its just-stopped
 * microphone here when the wake phrase fires, and the voice recorder
 * either takes it over within [ttlMs] — the note then starts on the
 * already-open device instead of paying a close + reopen across the
 * wake → talk handoff — or the owner reclaims and releases it once
 * it has gone stale. Generic over the parked value so the timing
 * rules are unit-testable without an AudioRecord.
 *
 * All methods are synchronized; the park, the take and the reclaim
 * happen on different threads (listener, service, listener again).
 */
class TimedParking<T>(private val ttlMs: Long) {
    private var value: T? = null
    private var parkedAtMs = 0L

    /** Park [v] (replacing anything already parked — the caller owns releasing the replaced value). */
    @Synchronized
    fun park(v: T, nowMs: Long) {
        value = v
        parkedAtMs = nowMs
    }

    /** Take whatever is parked, fresh or stale; the slot is empty afterwards. */
    @Synchronized
    fun take(): T? {
        val v = value
        value = null
        return v
    }

    /** Take the parked value only while it is within its freshness bound; a stale value stays parked. */
    @Synchronized
    fun takeIfFresh(nowMs: Long): T? {
        val v = value ?: return null
        if (nowMs - parkedAtMs > ttlMs) return null
        value = null
        return v
    }

    /** The parked value if it has gone stale (taking it out of the slot), else null. */
    @Synchronized
    fun expired(nowMs: Long): T? {
        val v = value ?: return null
        if (nowMs - parkedAtMs <= ttlMs) return null
        value = null
        return v
    }

    /** Whether anything is parked at all (freshness aside). */
    @Synchronized
    fun isParked(): Boolean = value != null

    /** Empty the slot, returning what was in it (for release on shutdown). */
    @Synchronized
    fun clear(): T? = take()
}
