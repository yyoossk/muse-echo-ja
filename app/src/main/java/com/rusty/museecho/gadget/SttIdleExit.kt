package com.rusty.museecho.gadget

/**
 * When the :stt process may exit outright (round-8 lightweighting).
 *
 * Releasing the resident recogniser (the round-2 idle release)
 * hands back the model, but the process itself — sherpa's native
 * libraries, its thread pools, a heap fragmented by hundreds of
 * decodes — stays resident forever. After a longer idle the whole
 * process now exits instead: the binding's death is a path the
 * client already handles (a note in flight at that moment fails
 * over to audio, and the client rebinds — restarting the process —
 * for the next request; a request whose send lands mid-shutdown
 * is retried once against the fresh binding, see [SenseVoice]).
 *
 * The exit is deliberately conservative, and every condition is
 * required:
 *  - No activity for [IDLE_EXIT_MS] — far longer than the
 *    recogniser's own idle release (3 minutes, see
 *    [SenseVoiceMemory.IDLE_RELEASE_MS]), so the exit only ever
 *    follows an idle release, never pre-empts one.
 *  - The recogniser is already released (nothing of value would
 *    be thrown away).
 *  - No streamed transcription is open (a stream's parts live in
 *    this process; exiting would orphan the note being recorded).
 *  - The process has served at least one request (a just-bound
 *    process awaiting its first request is never killed).
 *
 * Pure and unit-tested; [SttService]'s ticker evaluates it.
 */
object SttIdleExit {
    /** Idle bound after which the whole process may exit (the recogniser releases at 3 min). */
    const val IDLE_EXIT_MS = 10 * 60_000L

    fun shouldExit(
        lastActivityMs: Long,
        nowMs: Long,
        recognizerResident: Boolean,
        streamsOpen: Boolean,
    ): Boolean {
        if (lastActivityMs <= 0L) return false
        if (recognizerResident) return false
        if (streamsOpen) return false
        return nowMs - lastActivityMs >= IDLE_EXIT_MS
    }
}
