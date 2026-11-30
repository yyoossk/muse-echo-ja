package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadEtaTest {
    @Test
    fun formatsSpeeds() {
        assertEquals("512 B/秒", DownloadEta.formatSpeed(512.0))
        assertEquals("850 KB/秒", DownloadEta.formatSpeed(850.0 * 1024))
        assertEquals("1.0 MB/秒", DownloadEta.formatSpeed(1024.0 * 1024))
        assertEquals("12 MB/秒", DownloadEta.formatSpeed(12.4 * 1024 * 1024))
    }

    @Test
    fun formatsRemaining() {
        assertEquals("残りわずか", DownloadEta.formatRemaining(3))
        assertEquals("残り約15秒", DownloadEta.formatRemaining(15))
        assertEquals("残り約2分", DownloadEta.formatRemaining(120))
        assertEquals("残り約2分30秒", DownloadEta.formatRemaining(150))
        assertEquals("残り約1時間", DownloadEta.formatRemaining(3600))
        assertEquals("残り約1時間5分", DownloadEta.formatRemaining(3900))
    }

    @Test
    fun needsMovementBeforeItSpeaks() {
        val eta = DownloadEta(totalBytes = 20_000_000)
        assertNull(eta.sample(0, 0))
        // Too soon: the first second of a transfer says nothing honest.
        assertNull(eta.sample(500_000, 1_000))
        // No movement at all: no estimate either.
        val stalled = DownloadEta(totalBytes = 20_000_000)
        stalled.sample(100, 0)
        assertNull(stalled.sample(100, 5_000))
    }

    @Test
    fun estimatesFromTheWindow() {
        val eta = DownloadEta(totalBytes = 20_000_000)
        eta.sample(0, 0)
        // 4 MiB in 4 s = exactly 1 MiB/s; 20,000,000 - 4,194,304 bytes left
        // is 15.07 s at that speed, shown as 15.
        assertEquals("1.0 MB/秒・残り約15秒", eta.sample(4_194_304, 4_000))
    }
}
