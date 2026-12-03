package com.rusty.museecho.gadget

/**
 * A light integrity check for the downloaded models (the wake-word model
 * and the built-in voice pack), run at startup: not a hash verification —
 * the downloads already verify themselves — just "is everything that
 * should be in the folder actually there". A folder that was never
 * downloaded is not corrupt, just absent; a folder with some parts
 * missing is a broken install the user should be told to redo. Pure
 * logic, unit-tested.
 */
object ModelCheck {
    /** The names in [required] that are not among [present]. */
    fun missing(present: Collection<String>, required: List<String>): List<String> =
        required.filter { it !in present }

    /** Something is there, but not everything: a partial or broken install. */
    fun isCorrupt(present: Collection<String>, required: List<String>): Boolean =
        present.isNotEmpty() && missing(present, required).isNotEmpty()

    /**
     * A cheap fingerprint of a model's on-disk state — each part's
     * (name, length, last-modified), with -1 for an absent part —
     * used to skip the startup scan when nothing it reads has
     * changed (round-5 lightweighting). Any install, replacement or
     * truncation of a part changes the fingerprint; the scan itself
     * stays the authority on corruption.
     */
    fun fingerprint(parts: List<Triple<String, Long, Long>>): String =
        parts.sortedBy { it.first }
            .joinToString("|") { (name, length, mtime) -> "$name:$length:$mtime" }
}

/**
 * Partial (head + tail) verification for a large single-file model
 * (round-10 lightweighting).
 *
 * The SenseVoice model's full SHA-256 covers 239 MB; running it on
 * every periodic verification is minutes of flash reads on the Echo
 * for a check that almost always passes. The verified stamp now
 * (version 2) also records, per file, the SHA-256 of the first and
 * last [CHUNK_BYTES] — the stamp is written only after the FULL
 * hash has passed (right after a download, or when a stamp is
 * first created), and a periodic verification then compares size +
 * those two chunk hashes: a few MB of reads instead of the whole
 * file.
 *
 * The verdicts are deliberately conservative:
 *  - [Verdict.MATCH]: the stamp is a v2 stamp for exactly these
 *    files and both chunk hashes match.
 *  - [Verdict.MISMATCH]: a v2 stamp for these files whose chunk
 *    hashes differ — the caller must run the FULL check before
 *    declaring anything corrupt (a partial mismatch is a suspicion,
 *    never a verdict; the full hash may still pass, e.g. after a
 *    same-size in-place repair, and only it may condemn the file).
 *  - [Verdict.STALE_FORMAT]: no stamp, an old (v1) stamp, or an
 *    unparseable one — never a corruption verdict either: the
 *    caller runs the full check once and re-stamps in v2 shape.
 *
 * Pure and unit-tested; the file reading lives in the model owner.
 */
object PartialStamp {
    /** Head/tail chunk size: 1 MiB, or the whole file when smaller. */
    const val CHUNK_BYTES = 1024 * 1024

    private const val PREFIX = "v2"

    /** One file's partial fingerprint: its size and the head/tail chunk hashes (hex). */
    data class Part(val size: Long, val headHash: String, val tailHash: String)

    enum class Verdict { MATCH, MISMATCH, STALE_FORMAT }

    /**
     * The [start, end) byte ranges the chunk hashes cover for a
     * file of [size]: the head chunk and the tail chunk, as ONE
     * range when they overlap (a file of at most [CHUNK_BYTES] is
     * hashed whole, and its head and tail hashes are then the same
     * hash of the same bytes).
     */
    fun chunkRanges(size: Long): List<LongRange> {
        if (size <= 0L) return emptyList()
        if (size <= CHUNK_BYTES) return listOf(0L until size)
        return listOf(0L until CHUNK_BYTES.toLong(), (size - CHUNK_BYTES) until size)
    }

    /** The v2 stamp content: [base] (the owner's size/mtime stamp) plus one [Part] per file, in order. */
    fun encode(base: String, parts: List<Part>): String =
        parts.joinToString("|", prefix = "$PREFIX|$base|") { "${it.size}:${it.headHash}:${it.tailHash}" }

    /** The base stamp inside [content] (v2 or legacy), or null when there is no stamp text. */
    fun baseOf(content: String?): String? {
        val text = content?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (!text.startsWith("$PREFIX|")) return text
        return text.removePrefix("$PREFIX|").substringBefore('|').takeIf { it.isNotEmpty() }
    }

    /** The parts recorded in a v2 [content]; null for a legacy/unparseable stamp. */
    fun partsOf(content: String?): List<Part>? {
        val text = content?.trim()?.takeIf { it.startsWith("$PREFIX|") } ?: return null
        val segments = text.removePrefix("$PREFIX|").split('|')
        if (segments.size < 2) return null
        return segments.drop(1).map { seg ->
            val fields = seg.split(':')
            if (fields.size != 3) return null
            val size = fields[0].toLongOrNull() ?: return null
            Part(size, fields[1], fields[2])
        }
    }

    /**
     * Judge [content] (the stamp on disk) against [base] (the
     * owner's current size/mtime stamp) and [current] (the files'
     * partial fingerprints as read now). A base mismatch means the
     * files changed since the stamp was written, which the owner
     * already treats as "not verified" before this is consulted —
     * it is reported as [Verdict.STALE_FORMAT] (run the full check),
     * never as corruption.
     */
    fun verdict(content: String?, base: String, current: List<Part>): Verdict {
        if (baseOf(content) != base) return Verdict.STALE_FORMAT
        val recorded = partsOf(content) ?: return Verdict.STALE_FORMAT
        return if (recorded == current) Verdict.MATCH else Verdict.MISMATCH
    }
}
