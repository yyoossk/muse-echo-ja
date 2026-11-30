package com.rusty.museecho.gadget

import kotlin.math.sqrt

/**
 * The rolling history behind the home screen's microphone waveform: the
 * last [WINDOW_MS] of what the mic is hearing, as normalised levels
 * (0..1), so the user can see at a glance that their voice is being
 * picked up — the strip dances while they talk and sits flat in silence.
 *
 * Time is cut into [SLOT_MS] slots and each slot keeps the loudest level
 * pushed into it, so the two audio sources can feed it at their own
 * rates (the wake-word listener reads 100 ms buffers, the note recorder
 * 50 ms ones) and the strip still scrolls at one steady pace. Nothing
 * here captures audio: the levels are computed from buffers the app is
 * already reading, so the cost is a few array writes per buffer.
 */
class MicWaveform {
    private val slotNumbers = LongArray(SLOTS) { Long.MIN_VALUE }
    private val slotLevels = FloatArray(SLOTS)

    /** Record one buffer's level (0..1) at [nowMs]; a slot keeps its loudest push. */
    @Synchronized
    fun push(level: Float, nowMs: Long) {
        val slot = nowMs / SLOT_MS
        val i = Math.floorMod(slot, SLOTS)
        if (slotNumbers[i] == slot) {
            if (level > slotLevels[i]) slotLevels[i] = level
        } else {
            slotNumbers[i] = slot
            slotLevels[i] = level
        }
    }

    /** The window ending at [nowMs], oldest first, always [SLOTS] entries (0f where nothing was heard). */
    @Synchronized
    fun snapshot(nowMs: Long): List<Float> {
        val current = nowMs / SLOT_MS
        return (0 until SLOTS).map { k ->
            val slot = current - (SLOTS - 1) + k
            val i = Math.floorMod(slot, SLOTS)
            if (slotNumbers[i] == slot) slotLevels[i] else 0f
        }
    }

    @Synchronized
    fun clear() {
        slotNumbers.fill(Long.MIN_VALUE)
        slotLevels.fill(0f)
    }

    companion object {
        /** One bar of the strip: 100 ms of sound. */
        const val SLOT_MS = 100L

        /** Bars across the strip: 24 × 100 ms ≈ 2.4 seconds of history. */
        const val SLOTS = 24

        const val WINDOW_MS = SLOT_MS * SLOTS

        /**
         * RMS that reads as a full-height bar. Speech across a room is a
         * few hundred to a few thousand RMS (the wake gate sits at
         * 90–180), so a square-root curve against this ceiling keeps
         * ordinary voices visibly moving without pinning quiet rooms
         * to the floor.
         */
        const val FULL_RMS = 9_000.0

        /** A 16-bit PCM RMS level (0..32768, as [WakeWord.rms] returns) as a 0..1 display level. */
        fun normalizeRms(rms: Double): Float {
            if (rms <= 0.0) return 0f
            return sqrt(rms / FULL_RMS).toFloat().coerceIn(0f, 1f)
        }
    }
}
