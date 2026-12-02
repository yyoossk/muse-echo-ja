package com.rusty.museecho.gadget

import android.media.AudioRecord
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor

/**
 * Platform audio effects for the note recorder (round-3
 * lightweighting): noise suppression, automatic gain control and
 * acoustic echo cancellation are computed by the device's audio
 * HAL/DSP where it offers them — work the app's CPU used to leave
 * to chance, and a cleaner signal is also a cheaper one for the
 * recogniser (less noise energy to decode, steadier levels for the
 * silence trim).
 *
 * Everything here is best-effort by design: an effect the platform
 * doesn't offer is skipped, one whose creation throws is skipped,
 * and nothing in here can fail a recording. The Echo's MTK/Lineage
 * HAL may expose none of them — then recording proceeds exactly as
 * before. Effects are created per recording session (they bind to
 * the [AudioRecord]'s audio session) and released with it.
 */
object AudioEffects {
    /** A set of effects attached to one recording session; [release] frees them all. */
    class Attached(private val effects: List<android.media.audiofx.AudioEffect>) {
        /** Names of the effects that actually attached (for the recording log). */
        val names: List<String> = effects.map { it.descriptor.name }

        fun release() {
            for (e in effects) runCatching { e.enabled = false; e.release() }
        }
    }

    private val NONE = Attached(emptyList())

    /**
     * Attach the available effects to [record]'s session. Never
     * throws; returns [NONE] (empty names) when the platform offers
     * nothing.
     */
    fun attach(record: AudioRecord): Attached {
        val session = runCatching { record.audioSessionId }.getOrDefault(-1)
        if (session < 0) return NONE
        val out = mutableListOf<android.media.audiofx.AudioEffect>()
        runCatching {
            if (NoiseSuppressor.isAvailable()) {
                NoiseSuppressor.create(session)?.let { it.enabled = true; out.add(it) }
            }
        }
        runCatching {
            if (AutomaticGainControl.isAvailable()) {
                AutomaticGainControl.create(session)?.let { it.enabled = true; out.add(it) }
            }
        }
        runCatching {
            if (AcousticEchoCanceler.isAvailable()) {
                AcousticEchoCanceler.create(session)?.let { it.enabled = true; out.add(it) }
            }
        }
        return if (out.isEmpty()) NONE else Attached(out)
    }
}
