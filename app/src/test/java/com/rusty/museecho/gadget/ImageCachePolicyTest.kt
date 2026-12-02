package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Test

/** Round-5: the decoded-image cache adapts to the device's memory class. */
class ImageCachePolicyTest {
    private fun mb(v: Long) = v * 1024 * 1024

    @Test
    fun scalesWithTheClass() {
        assertEquals(mb(8), ImageCachePolicy.capacityBytes(128))
        assertEquals(mb(12), ImageCachePolicy.capacityBytes(192))
        assertEquals(mb(16), ImageCachePolicy.capacityBytes(256))
    }

    @Test
    fun clampsAtBothEnds() {
        assertEquals(ImageCachePolicy.MIN_BYTES, ImageCachePolicy.capacityBytes(16))
        assertEquals(ImageCachePolicy.MIN_BYTES, ImageCachePolicy.capacityBytes(0))
        assertEquals(ImageCachePolicy.MAX_BYTES, ImageCachePolicy.capacityBytes(512))
        assertEquals(ImageCachePolicy.MAX_BYTES, ImageCachePolicy.capacityBytes(4096))
    }
}
