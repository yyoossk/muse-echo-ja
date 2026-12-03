package com.rusty.museecho.gadget

import android.graphics.Bitmap
import java.io.File
import java.security.MessageDigest

/**
 * Pre-downscaled copies of the photo frame's pictures (round-5
 * lightweighting). The slideshow already decoded each photo at the
 * display's size (960×480) instead of full resolution, but it still
 * opened the original file every time — several megabytes of JPEG
 * off the card, parsed and sampled down, for a picture the frame
 * shows again and again. Now the first display of a photo also
 * writes a display-sized copy into the app cache; later
 * displays decode the copy (a few hundred KB) instead. The copies
 * are WebP since round 8 (see [formatFor]): at the same quality
 * a WebP copy is meaningfully smaller than the JPEG it replaced,
 * on disk and in the cache cap's budget.
 *
 * A copy's name carries a fingerprint of its source (path, length,
 * modification stamp), so replacing a photo under the same name
 * simply produces a different copy and the stale one ages out under
 * the cache cap (see [CacheCap]) — a copy can never show the wrong
 * picture. Generation is lazy (on first display, from the bitmap
 * that display already decoded — no second decode) and best-effort:
 * any failure leaves the slideshow exactly as it was.
 */
object SlideCopies {
    /** The copies' folder inside the app cache. */
    const val DIR_NAME = "slide-copies"

    /**
     * Quality for the copies: they are shown at 960×480, never edited or enlarged.
     * Round-11 lightweighting: 82 → 76, one notch lower — at display
     * size the difference is not visible (the copies are never
     * enlarged or edited), and every copy the frame caches is
     * smaller on disk and in the cache cap's budget.
     */
    const val QUALITY = 76

    /** The copies' file suffix (WebP since round 8; the name change also orphans old JPEG copies to the cache cap). */
    const val SUFFIX = ".webp"

    /**
     * The compress format for a copy on [sdkInt] (round-8
     * lightweighting): lossy WebP everywhere — the dedicated
     * WEBP_LOSSY constant from API 30, the original WEBP (also
     * lossy at a quality below 100) below it. Pure, so the choice
     * is unit-tested without a device.
     */
    fun formatFor(sdkInt: Int): Bitmap.CompressFormat =
        if (sdkInt >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP

    /** The copy's file name for [source]: a hash of its path and stamp, so a changed source names a new copy. */
    fun copyName(source: File): String {
        val key = "${source.absolutePath}|${source.length()}|${source.lastModified()}"
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(24) + SUFFIX
    }

    /** The copy file for [source] under [cacheDir] (whether or not it exists yet). */
    fun copyFile(cacheDir: File, source: File): File = File(File(cacheDir, DIR_NAME), copyName(source))

    /** The existing fresh copy for [source], or null when none was generated yet. */
    fun freshCopy(cacheDir: File, source: File): File? =
        copyFile(cacheDir, source).takeIf { it.isFile && it.length() > 0L }

    /**
     * Generate [source]'s copy NOW (round-7 lightweighting, item
     * 12 — mirrored from Muse Home in round 9): decode the source
     * at display size and write the copy, so an imported photo
     * never pays its full-size decode at display time. The decode
     * goes through [ImageCache.cached], whose sampled decode
     * applies the Downscale sampling and the OpaqueDecodePolicy
     * RGB_565 rule. Called by the photo import paths on their
     * background threads. Returns the copy, or null on any
     * failure — the display path then falls back to generating it
     * on first display, exactly as before.
     */
    fun generateCopy(cacheDir: File, source: File): File? {
        if (freshCopy(cacheDir, source) != null) return freshCopy(cacheDir, source)
        val bmp = runCatching {
            ImageCache.cached(
                source,
                EchoCommands.SCREEN_W,
                EchoCommands.SCREEN_H,
            )
        }.getOrNull() ?: return null
        return writeCopy(cacheDir, source, bmp)
    }

    /**
     * Write [bitmap] (the display-sized decode of [source]) as
     * [source]'s copy. Returns the copy on success, null on any
     * failure. Called on a background thread by the slideshow.
     */
    fun writeCopy(cacheDir: File, source: File, bitmap: Bitmap): File? = runCatching {
        val target = copyFile(cacheDir, source)
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.outputStream().buffered().use { out ->
            check(bitmap.compress(formatFor(android.os.Build.VERSION.SDK_INT), QUALITY, out)) { "compress failed" }
        }
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
        target.takeIf { it.isFile && it.length() > 0L }
    }.getOrNull()
}
