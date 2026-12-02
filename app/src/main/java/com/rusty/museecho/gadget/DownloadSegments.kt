package com.rusty.museecho.gadget

/**
 * The pure plan behind the SenseVoice model's parallel download
 * (round-3 lightweighting): the 239 MB model file comes down as
 * [SEGMENT_COUNT] ranged segments at once instead of one stream —
 * a single connection to the CDN was the slow way to fill a fast
 * pipe, and the download is a multi-minute wait on the Echo.
 *
 * The staged file is preallocated to the full size and each segment
 * writes only its own range, so the file's *length* says nothing
 * about progress: progress lives in a sidecar state — how many
 * bytes of each segment are contiguously present, counting from
 * the segment's start. A segment's bytes are only ever appended
 * within its range, so a per-segment count fully describes what a
 * resumed attempt still has to fetch, and a legacy single-stream
 * partial (a true prefix of the file) converts exactly: segments
 * the prefix covers are done, the one it ends inside is done up to
 * the prefix end.
 *
 * Pure and unit-tested; [SenseVoiceModel] does the HTTP and the
 * file writes, and falls back to the single-stream path whenever a
 * server refuses to honour ranges.
 */
object DownloadSegments {
    /** Parallel ranged connections for the model file. */
    const val SEGMENT_COUNT = 4

    /** One segment of the plan: byte range [start, end) of the whole file. */
    data class Segment(val index: Int, val start: Long, val end: Long) {
        val size: Long get() = end - start
    }

    /** Split [totalBytes] into [count] contiguous segments covering the whole file. */
    fun plan(totalBytes: Long, count: Int = SEGMENT_COUNT): List<Segment> {
        if (totalBytes <= 0 || count <= 0) return emptyList()
        val n = minOf(count.toLong(), totalBytes).toInt()
        val base = totalBytes / n
        val out = ArrayList<Segment>(n)
        var pos = 0L
        for (i in 0 until n) {
            val end = if (i == n - 1) totalBytes else pos + base
            out.add(Segment(i, pos, end))
            pos = end
        }
        return out
    }

    /**
     * Per-segment completed byte counts implied by a legacy
     * single-stream prefix of [prefixBytes]: what an interrupted
     * pre-parallel download left behind.
     */
    fun doneFromPrefix(segments: List<Segment>, prefixBytes: Long): LongArray =
        LongArray(segments.size) { i ->
            val s = segments[i]
            (prefixBytes - s.start).coerceIn(0L, s.size)
        }

    /** Total bytes present, given per-segment [done] counts. */
    fun totalDone(segments: List<Segment>, done: LongArray): Long {
        var sum = 0L
        for (i in segments.indices) sum += done.getOrElse(i) { 0L }.coerceIn(0L, segments[i].size)
        return sum
    }

    /** True when every segment is fully present. */
    fun complete(segments: List<Segment>, done: LongArray): Boolean =
        segments.indices.all { done.getOrElse(it) { 0L } >= segments[it].size }

    /** The sidecar state as text: one done-count per line, in segment order. */
    fun encodeState(done: LongArray): String = done.joinToString("\n")

    /** Parse a sidecar state; null when it doesn't describe [segments] (wrong count, bad numbers, out of range). */
    fun decodeState(text: String, segments: List<Segment>): LongArray? {
        val lines = text.trim().split("\n").filter { it.isNotEmpty() }
        if (lines.size != segments.size) return null
        val out = LongArray(segments.size)
        for (i in lines.indices) {
            val v = lines[i].trim().toLongOrNull() ?: return null
            if (v < 0 || v > segments[i].size) return null
            out[i] = v
        }
        return out
    }

    /** The Range header value for fetching segment [s] from its [done] count to its end. */
    fun rangeHeader(s: Segment, done: Long): String = "bytes=${s.start + done}-${s.end - 1}"
}
