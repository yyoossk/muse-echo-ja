package com.rusty.museecho.gadget

import android.media.ToneGenerator

/**
 * The service's cue beeps, on shared generators (round-9
 * lightweighting). Every cue — the thinking beep, the error beep,
 * the soft chime, the wake beep — used to construct its own
 * [ToneGenerator], start its tone, and release the generator from
 * a delayed coroutine. Now one generator per (stream, volume) pair
 * is created lazily and kept — a ToneGenerator's volume is fixed
 * at construction, so the pair is the exact key that keeps every
 * cue's stream/tone/duration/volume identical to the one-shot
 * behaviour — and a beep is just a startTone on the pair's
 * generator. The map is capped ([MAX_GENERATORS]): a cue with a
 * volume the map has no room for takes the one-shot path instead.
 *
 * Failure shape: if a generator cannot be constructed (or a
 * startTone on a shared one fails), [beep] falls back to the old
 * one-shot behaviour for that call — construct, play, delayed
 * release — so a cue is never lost to the reuse, and the next beep
 * retries the shared construction.
 */
class CueTones {
    private val generators = HashMap<Pair<Int, Int>, ToneGenerator>()

    /** Play [tone] for [durationMs] at [volume] on [stream]'s shared generator. */
    @Synchronized
    fun beep(stream: Int, tone: Int, durationMs: Int, volume: Int) {
        val key = stream to volume
        val shared = generators[key] ?: runCatching { ToneGenerator(stream, volume) }
            .getOrNull()?.takeIf { generators.size < MAX_GENERATORS }
            ?.also { generators[key] = it }
        if (shared != null) {
            if (runCatching { shared.startTone(tone, durationMs) }.isSuccess) return
            // A dead shared generator: drop it and fall through to
            // the one-shot path for this call.
            generators.remove(key)?.let { runCatching { it.release() } }
        }
        oneShot(stream, tone, durationMs, volume)
    }

    /** The pre-round-9 behaviour for one call: construct, play, release after the tone. */
    private fun oneShot(stream: Int, tone: Int, durationMs: Int, volume: Int) {
        runCatching {
            val gen = ToneGenerator(stream, volume)
            try {
                gen.startTone(tone, durationMs)
                AppExecutors.scheduler.schedule(
                    { runCatching { gen.release() } },
                    durationMs + 300L, java.util.concurrent.TimeUnit.MILLISECONDS,
                )
            } catch (e: Exception) {
                runCatching { gen.release() }
                throw e
            }
        }
    }

    /** Release every shared generator (service shutdown). */
    @Synchronized
    fun release() {
        generators.values.forEach { runCatching { it.release() } }
        generators.clear()
    }

    companion object {
        /** Most shared generators held (the service's cues use a handful of stream/volume pairs). */
        const val MAX_GENERATORS = 8
    }
}
