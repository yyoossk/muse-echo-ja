package com.rusty.museecho.gadget

/**
 * When the SenseVoice recognizer preloads (round-4 lightweighting).
 * Building the recognizer loads a ~240 MB model and warms its
 * threads — worth doing before the first note, but not worth
 * competing with the device while nothing suggests a note is coming.
 *
 * - A start the user caused (opening the app) preloads right away,
 *   as before: a note is probably coming.
 * - A boot or keep-alive start (nobody is standing at the device)
 *   waits for a moment that costs nothing — charging (the Echo Show
 *   lives plugged in, so this is still effectively immediate there),
 *   screen off — or for [MAX_DEFER_MS] to pass.
 * - While the system battery saver is on, only charging unlocks any
 *   preload at all.
 *
 * Pure decisions; GadgetService owns the broadcasts and the timer.
 */
object PreloadTiming {
    /** After this long deferred, the preload runs anyway (first-note latency wins). */
    const val MAX_DEFER_MS = 15 * 60_000L

    /** Why the service process came up. */
    enum class Entry { UI, BOOT, KEEPALIVE, OTHER }

    /** Whether the preload may run right now. */
    fun shouldPreloadNow(
        entry: Entry,
        charging: Boolean,
        screenOff: Boolean,
        powerSave: Boolean,
        deferredMs: Long,
    ): Boolean {
        if (powerSave) return charging
        if (charging || screenOff) return true
        if (entry == Entry.UI) return true
        return deferredMs >= MAX_DEFER_MS
    }
}
