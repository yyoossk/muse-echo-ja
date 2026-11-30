package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Test

class LinkWatchTest {
    @Test
    fun dropAfterConnectedNotifiesOnceAndRestoreNotifies() {
        val w = LinkWatch()
        assertEquals(LinkWatch.Event.NONE, w.onLink(Link.CONNECTING, paired = true))
        assertEquals(LinkWatch.Event.NONE, w.onLink(Link.CONNECTED, paired = true))
        assertEquals(LinkWatch.Event.DROPPED, w.onLink(Link.RECONNECTING, paired = true))
        // Still down: no repeat notifications.
        assertEquals(LinkWatch.Event.NONE, w.onLink(Link.CONNECTING, paired = true))
        assertEquals(LinkWatch.Event.NONE, w.onLink(Link.RECONNECTING, paired = true))
        assertEquals(LinkWatch.Event.RESTORED, w.onLink(Link.CONNECTED, paired = true))
        // A second drop notifies again.
        assertEquals(LinkWatch.Event.DROPPED, w.onLink(Link.RECONNECTING, paired = true))
    }

    @Test
    fun startupAndUnpairedStatesNeverNotify() {
        val w = LinkWatch()
        assertEquals(LinkWatch.Event.NONE, w.onLink(Link.NOT_PAIRED, paired = false))
        assertEquals(LinkWatch.Event.NONE, w.onLink(Link.CONNECTING, paired = false))
        assertEquals(LinkWatch.Event.NONE, w.onLink(Link.RECONNECTING, paired = false))
    }

    @Test
    fun unpairingResetsTheWatch() {
        val w = LinkWatch()
        w.onLink(Link.CONNECTED, paired = true)
        assertEquals(LinkWatch.Event.DROPPED, w.onLink(Link.RECONNECTING, paired = true))
        assertEquals(LinkWatch.Event.NONE, w.onLink(Link.NOT_PAIRED, paired = false))
        // Re-paired and connected again: no stale "restored".
        assertEquals(LinkWatch.Event.NONE, w.onLink(Link.CONNECTED, paired = true))
    }
}
