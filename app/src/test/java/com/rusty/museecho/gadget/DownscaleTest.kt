package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Decode sizing: the sample size is the smallest power of two that
 * still covers the target box, and fitWithin never upscales.
 */
class DownscaleTest {

    @Test
    fun sampleSizeForCameraPhotoToScreen() {
        // A 4000×3000 photo onto a 960×480 screen: /4 gives 1000×750
        // (still covers), /8 would give 500×375 (below the box).
        assertEquals(4, Downscale.sampleSize(4000, 3000, 960, 480))
    }

    @Test
    fun sampleSizeIsOneWhenTheSourceFits() {
        assertEquals(1, Downscale.sampleSize(800, 400, 960, 480))
        assertEquals(1, Downscale.sampleSize(960, 480, 960, 480))
    }

    @Test
    fun sampleSizeForThumbnails() {
        // /4 gives 1000×750 (covers 480×480); /8 would give 500×375 (height below the box).
        assertEquals(4, Downscale.sampleSize(4000, 3000, 480, 480))
        assertEquals(8, Downscale.sampleSize(8000, 6000, 480, 480))
    }

    @Test
    fun sampleSizeGuardsBadInput() {
        assertEquals(1, Downscale.sampleSize(0, 3000, 960, 480))
        assertEquals(1, Downscale.sampleSize(4000, 3000, 0, 480))
    }

    @Test
    fun fitWithinScalesToTheBox() {
        assertEquals(960 to 720, Downscale.fitWithin(4000, 3000, 960, 960))
        assertEquals(640 to 480, Downscale.fitWithin(4000, 3000, 640, 480))
    }

    @Test
    fun fitWithinNeverUpscales() {
        assertEquals(800 to 400, Downscale.fitWithin(800, 400, 960, 480))
    }
}
