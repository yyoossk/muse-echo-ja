package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The link detail strings are shown verbatim on the muse screen, in
 * the setup panel and (for RECONNECTING) as the foreground
 * notification's text — they must stay Japanese, with the dynamic
 * parts (HTTP status, seconds, device name) intact.
 */
class LinkDetailTextTest {
    @Test
    fun lookingUpIsJapanese() {
        assertEquals("Muse を探しています", LinkDetailText.LOOKING_UP)
    }

    @Test
    fun unreachableKeepsTheHttpStatus() {
        assertEquals("Muse に接続できません", LinkDetailText.unreachable(null))
        assertEquals("Muse が見つかりません（HTTP 503）", LinkDetailText.unreachable(503))
    }

    @Test
    fun reconnectingCountsWholeSeconds() {
        assertEquals("2 秒後に再接続します", LinkDetailText.reconnecting(2_000))
        assertEquals("120 秒後に再接続します", LinkDetailText.reconnecting(120_000))
    }

    @Test
    fun connectingToKeepsTheName() {
        assertEquals("Muse に接続中…", LinkDetailText.connectingTo("Muse"))
        assertEquals("my-vm に接続中…", LinkDetailText.connectingTo("my-vm"))
    }
}
