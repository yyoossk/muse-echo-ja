package com.rusty.museecho.gadget

/**
 * Bitmap decode sizing (round-2 lightweighting): a photo decoded at
 * its file's full resolution is held in memory at that size, but
 * nothing in this app is ever shown larger than the display. These
 * are the pure calculations behind decoding (and, where a full bitmap
 * already exists, shrinking) to a target box instead; the Android
 * call sites (Slideshow, BlobPage, Laptop) supply the readings.
 *
 * Pure and unit-tested.
 */
object Downscale {
    /**
     * The power-of-two sample size BitmapFactory should use so the
     * decoded size is the smallest power-of-two step that is still at
     * least [maxW]×[maxH] (or the source size, when the source is
     * already smaller than the box). 1 = decode as-is.
     */
    fun sampleSize(srcW: Int, srcH: Int, maxW: Int, maxH: Int): Int {
        if (srcW <= 0 || srcH <= 0 || maxW <= 0 || maxH <= 0) return 1
        var sample = 1
        while (srcW / (sample * 2) >= maxW && srcH / (sample * 2) >= maxH) sample *= 2
        return sample
    }

    /**
     * The size [srcW]×[srcH] scaled to fit inside [maxW]×[maxH],
     * keeping the aspect ratio; the source size itself when it
     * already fits (never upscale).
     */
    fun fitWithin(srcW: Int, srcH: Int, maxW: Int, maxH: Int): Pair<Int, Int> {
        if (srcW <= 0 || srcH <= 0 || maxW <= 0 || maxH <= 0) return srcW to srcH
        if (srcW <= maxW && srcH <= maxH) return srcW to srcH
        val scale = minOf(maxW.toDouble() / srcW, maxH.toDouble() / srcH)
        return (srcW * scale).toInt().coerceAtLeast(1) to (srcH * scale).toInt().coerceAtLeast(1)
    }
}
