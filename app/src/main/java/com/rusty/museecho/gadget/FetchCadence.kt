package com.rusty.museecho.gadget

/**
 * Fetch cadences aligned to the source's own update cycle
 * (round-8 lightweighting).
 *
 * The weather loop refetched every 30 minutes, but the source —
 * Open-Meteo — only republishes its model output about once an
 * hour: half of those fetches could only ever return the data the
 * previous fetch already had. After a successful fetch the loop
 * now sleeps until the source's next cycle boundary (the fetch
 * time plus one source cycle), with the old 30-minute cadence as
 * the FLOOR: a source whose cycle is unknown — or shorter than
 * the floor — is never fetched more often than the established
 * per-content cadences from the earlier rounds. Failures keep
 * their existing short retry; this policy only shapes the delay
 * after a SUCCESS.
 *
 * Pure and unit-tested.
 */
object FetchCadence {
    /** Open-Meteo's model publication cycle: about hourly. */
    const val WEATHER_SOURCE_CYCLE_MS = 60 * 60_000L

    /** The established weather cadence (rounds 3/5): never fetch more often than this. */
    const val WEATHER_FLOOR_MS = 30 * 60_000L

    /** The host the weather fetches go to (kept warm between fetches, see [HostWarmer]). */
    const val WEATHER_HOST = "api.open-meteo.com"

    /**
     * Delay after a successful fetch at [fetchedAtMs], evaluated
     * at [nowMs]: until the source's next cycle, but never less
     * than [floorMs] and never negative (a fetch already a cycle
     * old refetches at the floor, not immediately).
     */
    fun afterSuccessMs(
        fetchedAtMs: Long,
        nowMs: Long,
        sourceCycleMs: Long = WEATHER_SOURCE_CYCLE_MS,
        floorMs: Long = WEATHER_FLOOR_MS,
    ): Long {
        val untilNextCycle = fetchedAtMs + sourceCycleMs - nowMs
        return maxOf(floorMs, untilNextCycle)
    }
}
