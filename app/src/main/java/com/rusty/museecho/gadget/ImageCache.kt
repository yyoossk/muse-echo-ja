package com.rusty.museecho.gadget

import android.graphics.Bitmap
import java.io.File

/**
 * A byte-bounded least-recently-used cache (round-3 lightweighting),
 * pure and unit-tested: the eviction policy is plain Kotlin so it
 * can be verified without a device. [sizeOf] measures a value in
 * the cache's own units (bytes, for bitmaps).
 *
 * Eviction happens on [put]: least-recently-used entries leave
 * until the new value fits. A single value bigger than the whole
 * capacity is not cached at all (it would evict everything and
 * still not fit). [get] counts as a use. Not internally
 * synchronized beyond single-method locks; callers are the UI and
 * command threads, and a rare duplicate decode on a race is
 * harmless.
 */
class LruByteCache<K, V>(private val capacityBytes: Long, private val sizeOf: (V) -> Long) {
    private val map = LinkedHashMap<K, V>(16, 0.75f, true)

    var bytes: Long = 0
        private set

    val size: Int get() = synchronized(map) { map.size }

    @Synchronized
    operator fun get(key: K): V? = synchronized(map) { map[key] }

    @Synchronized
    fun put(key: K, value: V) {
        val cost = sizeOf(value)
        if (cost <= 0 || cost > capacityBytes) return
        synchronized(map) {
            map.remove(key)?.let { bytes -= sizeOf(it) }
            map[key] = value
            bytes += cost
            val it = map.entries.iterator()
            while (bytes > capacityBytes && it.hasNext()) {
                val e = it.next()
                if (e.key == key) continue
                bytes -= sizeOf(e.value)
                it.remove()
            }
        }
    }

    /** Drop the least-recently-used half of the cache's bytes (the light stage of a memory trim). */
    @Synchronized
    fun evictHalf() {
        synchronized(map) {
            val target = bytes / 2
            val it = map.entries.iterator()
            while (bytes > target && it.hasNext()) {
                val e = it.next()
                bytes -= sizeOf(e.value)
                it.remove()
            }
        }
    }

    @Synchronized
    fun clear() {
        synchronized(map) {
            map.clear()
            bytes = 0
        }
    }
}

/**
 * The app's decoded-image cache (round-3 lightweighting): the
 * slideshow, the blob's photo pages, the backgrounds and the laptop
 * pictures all decode through [EchoCommands.decodeSampledFile]
 * (round 2 made those decodes display-sized), but every display
 * decoded again from scratch — on the Echo's CPU a megapixel JPEG
 * decode is a visible pause, and flipping back and forth between
 * two photos paid it every time.
 *
 * Decodes now go through [cached]: a bitmap is keyed by the file,
 * its modification stamp and the requested bounds (the same file
 * at two sizes is two entries), and kept in an [LruByteCache]
 * capped at [CAPACITY_BYTES] — small next to the recogniser, big
 * enough for the handful of pictures on screen in a session.
 * A file whose stamp changes decodes fresh (stale entries age out
 * by LRU).
 *
 * Memory trims release it in stages (see GadgetService.onTrimMemory
 * and [MemoryStages]): light pressure drops the older half, strong
 * pressure drops all of it — images are the cheapest thing the app
 * holds, because they can always be decoded again.
 */
object ImageCache {
    /** Total decoded-bitmap bytes kept: ~12 MB. */
    const val CAPACITY_BYTES = 12L * 1024 * 1024

    private val cache = LruByteCache<String, Bitmap>(CAPACITY_BYTES) { it.byteCount.toLong() }

    /** Current cached bytes (diagnostics/tests). */
    val bytes: Long get() = cache.bytes

    /**
     * [file] decoded at most [maxW]×[maxH], from the cache when the
     * same decode was done before. A decode failure is not cached.
     */
    fun cached(file: File, maxW: Int, maxH: Int): Bitmap? {
        val key = "${file.absolutePath}|${file.length()}|${file.lastModified()}|${maxW}x$maxH"
        cache[key]?.let { if (!it.isRecycled) return it }
        // Hardware bitmaps (round 4): everything reached through
        // this cache is only ever drawn (slideshow, album thumbs,
        // the dream crop's source), so the decode may live on the
        // GPU; decodeSampledFile falls back to software on refusal.
        val decoded = EchoCommands.decodeSampledFile(file, maxW, maxH, hardware = true) ?: return null
        cache.put(key, decoded)
        return decoded
    }

    /** Light trim stage: drop the older half of the cached bytes. */
    fun evictHalf() = cache.evictHalf()

    /** Strong trim stage: drop everything (it all decodes again on demand). */
    fun clear() = cache.clear()
}

/**
 * Which memory a system trim signal should release (round-3
 * lightweighting), as a pure decision so the staging is testable:
 *
 *  - Stage 1 (the app went to the background / UI hidden, or the
 *    system is moderately tight): the image cache's older half —
 *    cheap to rebuild, and the app isn't being looked at.
 *  - Stage 2 (running-critical or complete): the whole image cache
 *    AND the SenseVoice recogniser — the recogniser follows the
 *    same levels [SenseVoiceMemory.shouldReleaseForTrim] already
 *    used; it is the app's biggest resident cost after the images.
 *  - Stage 0: nothing (running normally / merely "moderate" in the
 *    ComponentCallbacks2 sense of level 5–10 foreground trims).
 *
 * The levels are android.content.ComponentCallbacks2 constants,
 * mirrored as literals to stay plain-JVM testable (same convention
 * as [SenseVoiceMemory]).
 */
object MemoryStages {
    const val STAGE_NONE = 0
    const val STAGE_IMAGES = 1
    const val STAGE_ALL = 2

    // ComponentCallbacks2 levels.
    const val TRIM_UI_HIDDEN = 20
    const val TRIM_BACKGROUND = 40
    const val TRIM_MODERATE = 60
    const val TRIM_COMPLETE = 80
    const val TRIM_RUNNING_MODERATE = 5
    const val TRIM_RUNNING_LOW = 10
    const val TRIM_RUNNING_CRITICAL = 15

    fun stageFor(level: Int): Int = when {
        level >= TRIM_MODERATE || level == TRIM_RUNNING_CRITICAL -> STAGE_ALL
        level >= TRIM_UI_HIDDEN -> STAGE_IMAGES
        else -> STAGE_NONE
    }
}
