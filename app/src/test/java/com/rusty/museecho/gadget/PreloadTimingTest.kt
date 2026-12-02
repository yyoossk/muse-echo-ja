package com.rusty.museecho.gadget

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Recogniser preload timing (round 4): free moments first, the user start unchanged. */
class PreloadTimingTest {
    private val cap = PreloadTiming.MAX_DEFER_MS

    @Test
    fun aUserStartPreloadsAtOnce() {
        assertTrue(PreloadTiming.shouldPreloadNow(PreloadTiming.Entry.UI, charging = false, screenOff = false, powerSave = false, deferredMs = 0))
    }

    @Test
    fun aBootStartWaitsForAFreeMoment() {
        assertFalse(PreloadTiming.shouldPreloadNow(PreloadTiming.Entry.BOOT, charging = false, screenOff = false, powerSave = false, deferredMs = 0))
        assertFalse(PreloadTiming.shouldPreloadNow(PreloadTiming.Entry.KEEPALIVE, charging = false, screenOff = false, powerSave = false, deferredMs = 60_000))
        // Charging (the Echo's normal state) or screen-off unlock it.
        assertTrue(PreloadTiming.shouldPreloadNow(PreloadTiming.Entry.BOOT, charging = true, screenOff = false, powerSave = false, deferredMs = 0))
        assertTrue(PreloadTiming.shouldPreloadNow(PreloadTiming.Entry.BOOT, charging = false, screenOff = true, powerSave = false, deferredMs = 0))
        // And the defer cap eventually wins outright.
        assertTrue(PreloadTiming.shouldPreloadNow(PreloadTiming.Entry.BOOT, charging = false, screenOff = false, powerSave = false, deferredMs = cap))
    }

    @Test
    fun theBatterySaverHoldsEverythingButCharging() {
        assertFalse(PreloadTiming.shouldPreloadNow(PreloadTiming.Entry.UI, charging = false, screenOff = true, powerSave = true, deferredMs = cap))
        assertTrue(PreloadTiming.shouldPreloadNow(PreloadTiming.Entry.UI, charging = true, screenOff = false, powerSave = true, deferredMs = 0))
    }
}
