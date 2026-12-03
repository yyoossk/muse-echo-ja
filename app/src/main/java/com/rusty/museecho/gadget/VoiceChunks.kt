package com.rusty.museecho.gadget

/**
 * Chunked decoding for on-device transcription (SenseVoice speed fix:
 * a long note is decoded in bounded pieces instead of one long pass).
 * The note is cut at the quietest frame near each 15-second mark —
 * mid-word cuts would cost accuracy, silence cuts cost nothing — and
 * each chunk is decoded in turn; the texts are joined in order.
 *
 * The chunks are decoded sequentially on the one cached recogniser, on
 * purpose: a second recogniser instance would hold another copy of the
 * 239 MB model, which the Echo's memory cannot afford. Sequential
 * chunking still wins: the decoder's per-chunk state stays small, and
 * a failure loses one chunk's text, not the whole note's shape.
 *
 * Pure and unit-tested.
 */
object VoiceChunks {
    /** Longest single decode: 15 s of 16 kHz audio. */
    const val MAX_CHUNK_SAMPLES = 15 * VoiceRecorder.RATE

    /** How far either side of the 15 s mark to look for a quiet cut point: 3 s. */
    const val SEARCH_SAMPLES = 3 * VoiceRecorder.RATE

    /** Split [pcm] (16 kHz mono PCM16) into chunks of at most ~[MAX_CHUNK_SAMPLES] samples. */
    fun split(pcm: ByteArray): List<ByteArray> {
        val total = pcm.size / 2
        if (total <= MAX_CHUNK_SAMPLES) return listOf(pcm)
        val ranges = splitRanges(total, VoiceTrim.frameRms(pcm), VoiceTrim.FRAME_SAMPLES)
        return ranges.map { (s, e) -> pcm.copyOfRange(s * 2, e * 2) }
    }

    /**
     * Sample ranges [start, end) covering [totalSamples], cut at the
     * quietest frame within [SEARCH_SAMPLES] of each [MAX_CHUNK_SAMPLES]
     * mark (or exactly at the mark when no frame data is available).
     */
    fun splitRanges(totalSamples: Int, frameRms: DoubleArray, frameSamples: Int): List<Pair<Int, Int>> {
        if (totalSamples <= 0 || frameSamples <= 0) return listOf(0 to maxOf(totalSamples, 0))
        val out = mutableListOf<Pair<Int, Int>>()
        var pos = 0
        while (totalSamples - pos > MAX_CHUNK_SAMPLES) {
            val target = pos + MAX_CHUNK_SAMPLES
            var cut = target
            if (frameRms.isNotEmpty()) {
                val loFrame = maxOf(0, (target - SEARCH_SAMPLES) / frameSamples)
                val hiFrame = minOf(frameRms.size - 1, (target + SEARCH_SAMPLES) / frameSamples)
                var cutFrame = target / frameSamples
                var best = Double.MAX_VALUE
                for (f in loFrame..hiFrame) {
                    if (frameRms[f] < best) {
                        best = frameRms[f]
                        cutFrame = f
                    }
                }
                cut = cutFrame * frameSamples
            }
            cut = cut.coerceIn(pos + frameSamples, totalSamples)
            out.add(pos to cut)
            pos = cut
        }
        out.add(pos to totalSamples)
        return out
    }

    /** The note's text from its chunks' texts: blanks dropped, joined in order (Japanese needs no separator). */
    fun joinTexts(parts: List<String>): String =
        parts.map { it.trim() }.filter { it.isNotEmpty() }.joinToString("").trim()

    /** Sealed frames (see LiveTrimmedNote) needed before a head segment is worth handing over: 3 s. */
    const val MIN_SEAL_FRAMES = 60

    /**
     * How many of the [sealedFrames] final frames at a note's head
     * to hand to the recogniser now (round-3 lightweighting, the
     * recording/recognition overlap): nothing below
     * [MIN_SEAL_FRAMES] (a shorter head isn't worth a decode of its
     * own), the whole sealed head when it fits in one chunk, and
     * otherwise the first [splitRanges] cut of the sealed head —
     * the quietest frame near the 15 s mark, the same seam the
     * post-stop path would have chosen, so a streamed note is cut
     * exactly where an unstreamed one is. [sealedRms] is the sealed
     * head's per-frame energy map.
     */
    fun sealDrainFrames(sealedFrames: Int, sealedRms: DoubleArray, frameSamples: Int): Int {
        if (sealedFrames < MIN_SEAL_FRAMES || frameSamples <= 0) return 0
        val sealedSamples = sealedFrames * frameSamples
        if (sealedSamples <= MAX_CHUNK_SAMPLES) return sealedFrames
        val first = splitRanges(sealedSamples, sealedRms, frameSamples).firstOrNull() ?: return sealedFrames
        return (first.second / frameSamples).coerceIn(1, sealedFrames)
    }

    /** Smallest stream part worth sending at all: 0.5 s of frames (round-4 cadence batching). */
    const val MIN_PART_FRAMES = 10

    /** Sealed frames to accumulate before a stream part is sent in the normal course: 2 s. */
    const val BATCH_FRAMES = 40

    /** Trailing quiet frames that mark a pause boundary: 0.5 s. */
    const val PAUSE_FRAMES = 10

    /**
     * How many of the [sealedFrames] final frames to hand over as a
     * stream part NOW (round-4 lightweighting, streaming cadence).
     * Round 3 drained the sealed head the moment it reached
     * [MIN_SEAL_FRAMES] and then again on nearly every read buffer
     * after that — each drain a file write, an IPC and a decode
     * start for a few frames of audio. Now a part is sent only when
     * [BATCH_FRAMES] have accumulated, or at a pause boundary (the
     * speaker paused: [trailingSilenceFrames] of quiet at the tail)
     * with at least [MIN_PART_FRAMES] to send, so parts are ~2 s of
     * speech or one phrase, never crumbs. The amount itself follows
     * the same seam rule as [sealDrainFrames]: the whole head when
     * it fits one chunk, else the first [splitRanges] cut.
     */
    fun streamDrainFrames(
        sealedFrames: Int,
        sealedRms: DoubleArray,
        frameSamples: Int,
        trailingSilenceFrames: Int,
        batchFrames: Int = BATCH_FRAMES,
    ): Int {
        if (sealedFrames < MIN_PART_FRAMES || frameSamples <= 0) return 0
        val pauseBoundary = trailingSilenceFrames >= PAUSE_FRAMES
        if (sealedFrames < batchFrames && !pauseBoundary) return 0
        val sealedSamples = sealedFrames * frameSamples
        if (sealedSamples <= MAX_CHUNK_SAMPLES) return sealedFrames
        val first = splitRanges(sealedSamples, sealedRms, frameSamples).firstOrNull() ?: return sealedFrames
        return (first.second / frameSamples).coerceIn(1, sealedFrames)
    }
}
