package com.rusty.museecho.gadget

/**
 * The :stt process's memory self-watch (round-4 lightweighting). The
 * recognizer process holds a ~240 MB model; if its footprint keeps
 * growing (a fragmented heap, a leaking decode), the OS would
 * eventually kill it mid-note. Instead the process watches its own
 * PSS on the idle ticker: over the high watermark it releases the
 * recognizer (the big resident cost); if the NEXT check still finds
 * it over the critical watermark after that release, the process
 * exits so the next note rebinds to a fresh, healthy process —
 * pending notes fail over to audio exactly as if the OS had killed
 * it, but nothing is lost mid-decode.
 *
 * Pure decisions only; SttService reads the PSS and acts.
 */
object SttMemoryWatch {
    /** Above this PSS the resident recognizer is released at the next idle check. */
    const val HIGH_PSS_BYTES = 700L * 1024 * 1024

    /** Still above this PSS after a release: the process restarts itself clean. */
    const val CRITICAL_PSS_BYTES = 850L * 1024 * 1024

    enum class Action { NONE, RELEASE, RESTART }

    /**
     * What to do at one check. [releasedForMemory] is true when the
     * previous check already released the recognizer for memory: a
     * process still over the critical mark without the model resident
     * has nothing left to give back, so it restarts.
     */
    fun decide(pssBytes: Long, releasedForMemory: Boolean): Action = when {
        pssBytes >= CRITICAL_PSS_BYTES && releasedForMemory -> Action.RESTART
        pssBytes >= HIGH_PSS_BYTES -> Action.RELEASE
        else -> Action.NONE
    }
}
