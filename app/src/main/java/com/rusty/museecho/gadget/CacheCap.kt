package com.rusty.museecho.gadget

import java.io.File

/**
 * An overall size cap for the app's cache directory (round-5
 * lightweighting). Individual caches had their own discipline — the
 * image cache is byte-bounded in memory, the :stt staging files are
 * swept when stale, the slideshow's downscaled copies (also this
 * round) live here — but nothing bounded the directory as a whole:
 * resumable download parts, staging leftovers and copies could in
 * principle accumulate past any one feature's view.
 *
 * The sweep is conservative on purpose. It only runs over the cap,
 * it only ever deletes files at least [MIN_AGE_MS] old (a live
 * download's parts or a note being staged are minutes old at most,
 * and are untouchable), and it deletes oldest-first, stopping as
 * soon as the total is back under the cap. The eviction choice is
 * pure ([evictions]) so the policy is unit-testable; [sweep] is the
 * thin filesystem walk that feeds it, run from the housekeeping loop.
 */
object CacheCap {
    /** Total cache budget: the SenseVoice staged download alone is ~239 MB at its peak. */
    const val CAP_BYTES = 512L * 1024 * 1024

    /**
     * The image sub-cap (round-7 lightweighting): the slideshow's
     * display copies ([SlideCopies]) are the cache's one
     * grow-forever-by-design tenant — one copy per photo ever
     * shown. They get their own budget inside the total, so a
     * large photo library can never squeeze out the working
     * caches (download parts, staging) — and the working caches
     * can never squeeze out more than their share either. The two
     * sub-caps sum to [CAP_BYTES]: the total is unchanged.
     */
    const val IMAGE_CAP_BYTES = 192L * 1024 * 1024

    /** The non-image sub-cap: everything that is not a slideshow copy (see [IMAGE_CAP_BYTES]). */
    const val OTHER_CAP_BYTES = CAP_BYTES - IMAGE_CAP_BYTES

    /** Nothing younger than this is ever evicted: in-flight work is untouchable. */
    const val MIN_AGE_MS = 60L * 60_000L

    /** One cache file's facts, as the policy sees them. */
    data class Entry(val path: String, val sizeBytes: Long, val modifiedMs: Long)

    /** Which sub-cap a cache file counts against. */
    enum class Category { IMAGE, OTHER }

    /**
     * A file's category: the slideshow copies live in their own
     * folder ([SlideCopies.DIR_NAME]) under the cache dir, and
     * that folder's files are the images; everything else — model
     * download parts, :stt staging, the HTTP disk cache, the
     * fixed-phrase speech files — is other.
     */
    fun categoryOf(path: String): Category =
        if (path.replace('\\', '/').contains("/" + SlideCopies.DIR_NAME + "/")) Category.IMAGE else Category.OTHER

    /**
     * Which of [entries] to delete so the total fits [capBytes]:
     * none while the total is under the cap; otherwise the oldest
     * entries first (never one younger than [MIN_AGE_MS] at [nowMs]),
     * stopping as soon as the remainder fits. If even deleting every
     * eligible file cannot reach the cap, all eligible files go —
     * the young remainder is what it is.
     */
    fun evictions(entries: List<Entry>, nowMs: Long, capBytes: Long = CAP_BYTES): List<String> =
        evictions(entries, nowMs, capBytes, IMAGE_CAP_BYTES, OTHER_CAP_BYTES)

    /**
     * The sub-capped eviction choice (round-7 lightweighting):
     * like [evictions], but each category must ALSO fit its own
     * sub-cap ([imageCapBytes] / [otherCapBytes]). A category over
     * its sub-cap sheds its oldest eligible files until it fits,
     * even when the total is under [capBytes]; the total cap then
     * applies across what remains, oldest first, as before. The
     * young-file protection is identical everywhere.
     */
    fun evictions(
        entries: List<Entry>,
        nowMs: Long,
        capBytes: Long = CAP_BYTES,
        imageCapBytes: Long = IMAGE_CAP_BYTES,
        otherCapBytes: Long = OTHER_CAP_BYTES,
    ): List<String> {
        val out = mutableListOf<String>()
        val evicted = mutableSetOf<String>()
        var imageTotal = 0L
        var otherTotal = 0L
        for (e in entries) {
            if (categoryOf(e.path) == Category.IMAGE) imageTotal += e.sizeBytes else otherTotal += e.sizeBytes
        }
        // Evict the oldest eligible of [candidates] until [current]
        // (the running total they count against) fits [cap];
        // [debit] subtracts each evicted entry from its total(s).
        fun shed(candidates: List<Entry>, cap: Long, current: () -> Long, debit: (Entry) -> Unit) {
            for (e in candidates.sortedBy { it.modifiedMs }) {
                if (current() <= cap) break
                if (e.path in evicted) continue
                if (nowMs - e.modifiedMs < MIN_AGE_MS) continue
                evicted += e.path
                out += e.path
                debit(e)
            }
        }
        shed(entries.filter { categoryOf(it.path) == Category.IMAGE }, imageCapBytes,
            { imageTotal }, { imageTotal -= it.sizeBytes })
        shed(entries.filter { categoryOf(it.path) == Category.OTHER }, otherCapBytes,
            { otherTotal }, { otherTotal -= it.sizeBytes })
        // The total cap over what the sub-caps left behind.
        shed(entries, capBytes, { imageTotal + otherTotal }, { e ->
            if (categoryOf(e.path) == Category.IMAGE) imageTotal -= e.sizeBytes else otherTotal -= e.sizeBytes
        })
        return out
    }

    /**
     * Walk [cacheDir] (recursively; the slideshow copies live in a
     * subfolder) and delete what [evictions] chooses. Returns the
     * bytes freed. Best-effort throughout: a file that won't delete
     * is left for the next pass.
     */
    fun sweep(cacheDir: File, nowMs: Long): Long {
        val files = mutableListOf<File>()
        runCatching {
            cacheDir.walkTopDown().forEach { f -> if (f.isFile) files += f }
        }
        if (files.isEmpty()) return 0L
        val entries = files.map { Entry(it.absolutePath, it.length(), it.lastModified()) }
        var freed = 0L
        for (path in evictions(entries, nowMs)) {
            val f = File(path)
            val size = f.length()
            if (runCatching { f.delete() }.getOrDefault(false)) freed += size
        }
        return freed
    }
}
