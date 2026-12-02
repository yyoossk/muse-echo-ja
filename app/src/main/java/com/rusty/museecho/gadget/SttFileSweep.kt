package com.rusty.museecho.gadget

/**
 * Sweeping stale transcription staging files (round-4 lightweighting).
 * Notes and stream parts normally delete their cache file the moment
 * they are consumed, but a crash between staging and consumption
 * leaves one behind. At service start each process sweeps files older
 * than [STALE_MS]: old enough that no live decode can still be
 * reading them (a decode holds a file for seconds, and a note's whole
 * lifetime is capped well under this), young enough that the sweep
 * never races an in-flight note staged by the other process.
 */
object SttFileSweep {
    const val STALE_MS = 10 * 60_000L

    /** Whether a staging file last modified at [mtimeMs] is stale at [nowMs]. */
    fun isStale(mtimeMs: Long, nowMs: Long): Boolean =
        mtimeMs > 0L && nowMs - mtimeMs >= STALE_MS

    /** Whether [name] is one of the transcription staging files. */
    fun isStagingName(name: String): Boolean =
        name.startsWith(SttProtocol.FILE_PREFIX) && name.endsWith(SttProtocol.FILE_SUFFIX)
}
