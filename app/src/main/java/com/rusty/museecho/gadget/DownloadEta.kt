package com.rusty.museecho.gadget

import java.util.Locale

/**
 * Transfer speed and time-remaining for the model downloads, from byte
 * samples the download loops already produce for the percent display.
 * Pure logic so the wording can be unit-tested: feed [sample] the bytes
 * done so far and it answers a short Japanese detail ("1.0 MB/秒・残り約
 * 15秒"), or null while there isn't enough movement to judge — the first
 * couple of seconds of any transfer lie, so nothing shows until then.
 *
 * The speed is measured over a trailing window (20 s), not from the very
 * start, so a fast beginning doesn't promise a fast finish on a line that
 * slows down (and a resumed download's instant "already have it" jump
 * washes out of the window instead of skewing the estimate forever).
 */
class DownloadEta(private val totalBytes: Long) {
    private data class Sample(val atMs: Long, val done: Long)

    private val samples = ArrayDeque<Sample>()

    /** Record [doneBytes] transferred at [nowMs]; the detail text, or null when it's too early to say. */
    fun sample(doneBytes: Long, nowMs: Long): String? {
        samples.addLast(Sample(nowMs, doneBytes))
        while (samples.size > 2 && nowMs - samples.first().atMs > WINDOW_MS) samples.removeFirst()
        if (samples.size < 2) return null
        val first = samples.first()
        val last = samples.last()
        val elapsedMs = last.atMs - first.atMs
        if (elapsedMs < MIN_ELAPSED_MS) return null
        val moved = last.done - first.done
        if (moved <= 0) return null
        val bytesPerSec = moved * 1000.0 / elapsedMs
        if (bytesPerSec <= 0) return null
        val remainingBytes = (totalBytes - last.done).coerceAtLeast(0)
        val remainingSec = (remainingBytes / bytesPerSec).toLong()
        return detail(bytesPerSec, remainingSec)
    }

    companion object {
        const val WINDOW_MS = 20_000L
        const val MIN_ELAPSED_MS = 2_000L

        /** "850 KB/秒" / "1.0 MB/秒" / "12.5 MB/秒" — one decimal at most, and only where it matters. */
        fun formatSpeed(bytesPerSec: Double): String = when {
            bytesPerSec < 1024 -> "${bytesPerSec.toLong()} B/秒"
            bytesPerSec < 1024.0 * 1024 -> "${(bytesPerSec / 1024).toLong()} KB/秒"
            else -> {
                val mb = bytesPerSec / (1024.0 * 1024)
                if (mb >= 10) "${mb.toLong()} MB/秒"
                else String.format(Locale.US, "%.1f MB/秒", mb)
            }
        }

        /** "残りわずか" / "残り約15秒" / "残り約2分30秒" / "残り約1時間5分". */
        fun formatRemaining(seconds: Long): String = when {
            seconds <= 5 -> "残りわずか"
            seconds < 60 -> "残り約${seconds}秒"
            seconds < 3600 -> {
                val m = seconds / 60
                val s = seconds % 60
                if (s == 0L) "残り約${m}分" else "残り約${m}分${s}秒"
            }
            else -> {
                val h = seconds / 3600
                val m = (seconds % 3600) / 60
                if (m == 0L) "残り約${h}時間" else "残り約${h}時間${m}分"
            }
        }

        fun detail(bytesPerSec: Double, remainingSeconds: Long): String =
            "${formatSpeed(bytesPerSec)}・${formatRemaining(remainingSeconds)}"
    }
}
