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
class LruByteCache<K, V>(
    private val capacityBytes: Long,
    /** Most entries held at once, whatever the byte room (round-9 lightweighting); unbounded by default. */
    private val maxEntries: Int = Int.MAX_VALUE,
    private val sizeOf: (V) -> Long,
) {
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
            while ((bytes > capacityBytes || map.size > maxEntries) && it.hasNext()) {
                val e = it.next()
                if (e.key == key) continue
                bytes -= sizeOf(e.value)
                it.remove()
            }
        }
    }

    /** Drop every entry matching [predicate]; returns how many went. */
    @Synchronized
    fun evictIf(predicate: (K, V) -> Boolean): Int {
        var removed = 0
        synchronized(map) {
            val it = map.entries.iterator()
            while (it.hasNext()) {
                val e = it.next()
                if (predicate(e.key, e.value)) {
                    bytes -= sizeOf(e.value)
                    it.remove()
                    removed++
                }
            }
        }
        return removed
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
/**
 * How much decoded-image memory the cache may hold, by the
 * device's memory class (round-5 lightweighting): the fixed 12 MB
 * was sized for the Echo, but the same build runs on phones with
 * several times its RAM (where a bigger cache is free speed) and
 * the class is the platform's own statement of how much heap an app
 * may treat as normal. Roughly a sixteenth of the class, clamped
 * so neither end does something silly. Pure, so it is testable.
 */
object ImageCachePolicy {
    const val MIN_BYTES = 4L * 1024 * 1024
    const val MAX_BYTES = 24L * 1024 * 1024

    /** The capacity for a device whose ActivityManager memory class is [memoryClassMb] MB. */
    fun capacityBytes(memoryClassMb: Int): Long {
        val mb = (memoryClassMb / 16).coerceIn(4, 24)
        return mb * 1024L * 1024L
    }

    /**
     * The most entries a cache of [capacityBytes] may hold
     * (round-9 lightweighting): the byte cap alone lets thousands
     * of tiny entries accumulate (each a key string, a bitmap and
     * map overhead the byte count understates), so the count is
     * capped too — roughly one entry per 48 KB of capacity,
     * clamped so small caches still hold a working set and large
     * ones stay bounded.
     */
    fun maxEntries(capacityBytes: Long): Int =
        (capacityBytes / (48 * 1024)).toInt().coerceIn(64, 512)
}

object ImageCache {
    /** Total decoded-bitmap bytes kept when no device class was installed: ~12 MB, as before. */
    const val CAPACITY_BYTES = 12L * 1024 * 1024

    /** A cached bitmap and the screen generation that decoded it (see [advanceGeneration]). */
    private class Entry(val bitmap: Bitmap, val generation: Int)

    @Volatile
    private var cache = LruByteCache<String, Entry>(CAPACITY_BYTES, ImageCachePolicy.maxEntries(CAPACITY_BYTES)) { it.bitmap.byteCount.toLong() }

    @Volatile
    private var installedCapacity = CAPACITY_BYTES

    /**
     * The current screen generation (round-6 lightweighting):
     * every decode is stamped with it, and [advanceGeneration]
     * drops the previous screens' stamps.
     */
    @Volatile
    private var generation = 0

    /**
     * Size the cache for this device (round-5 lightweighting, see
     * [ImageCachePolicy]). Called once at service start, before the
     * first decode of the run; a call with a different class than
     * the installed one replaces the cache (its entries decode
     * again on demand).
     */
    fun install(memoryClassMb: Int) {
        val capacity = ImageCachePolicy.capacityBytes(memoryClassMb)
        if (capacity == installedCapacity) return
        installedCapacity = capacity
        cache = LruByteCache(capacity, ImageCachePolicy.maxEntries(capacity)) { it.bitmap.byteCount.toLong() }
    }

    /** Current cached bytes (diagnostics/tests). */
    val bytes: Long get() = cache.bytes

    /**
     * [file] decoded at most [maxW]×[maxH], from the cache when the
     * same decode was done before. A decode failure is not cached.
     */
    fun cached(file: File, maxW: Int, maxH: Int): Bitmap? {
        val key = "${file.absolutePath}|${file.length()}|${file.lastModified()}|${maxW}x$maxH"
        cache[key]?.let { if (!it.bitmap.isRecycled) return it.bitmap }
        // Hardware bitmaps (round 4): everything reached through
        // this cache is only ever drawn (slideshow, album thumbs,
        // the dream crop's source), so the decode may live on the
        // GPU; decodeSampledFile falls back to software on refusal.
        val decoded = EchoCommands.decodeSampledFile(file, maxW, maxH, hardware = true) ?: return null
        cache.put(key, Entry(decoded, generation))
        return decoded
    }

    /**
     * A screen switch (round-6 lightweighting): the screens that
     * just left stop holding their decoded images. Entries decoded
     * under an older generation are dropped now instead of ageing
     * out by LRU while the new screen decodes its own — the two
     * screens' images are never all resident. Bitmaps still on
     * screen (the outgoing screen fading out) are held by the
     * composition itself, not by this cache, so nothing visible
     * flickers; a screen the user returns to simply decodes again.
     * Wired into the navigation switch points in MuseEchoApp and
     * IntegratedRoot.
     */
    fun advanceGeneration() {
        val current = ++generation
        cache.evictIf { _, entry -> entry.generation < current }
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

    /**
     * The deepest stage (round-8 lightweighting): everything
     * [STAGE_ALL] releases, plus the retained holders that are
     * pure rebuild cost — the blob's rendered-sound cache and the
     * on-disk wake-grammar cache files. Only the system's
     * strongest signal (TRIM_COMPLETE: the process is next in
     * line to be killed) asks for this rung.
     */
    const val STAGE_DEEP = 3

    // ComponentCallbacks2 levels.
    const val TRIM_UI_HIDDEN = 20
    const val TRIM_BACKGROUND = 40
    const val TRIM_MODERATE = 60
    const val TRIM_COMPLETE = 80
    const val TRIM_RUNNING_MODERATE = 5
    const val TRIM_RUNNING_LOW = 10
    const val TRIM_RUNNING_CRITICAL = 15

    fun stageFor(level: Int): Int = when {
        level >= TRIM_COMPLETE -> STAGE_DEEP
        level >= TRIM_MODERATE || level == TRIM_RUNNING_CRITICAL -> STAGE_ALL
        level >= TRIM_UI_HIDDEN -> STAGE_IMAGES
        else -> STAGE_NONE
    }
}
