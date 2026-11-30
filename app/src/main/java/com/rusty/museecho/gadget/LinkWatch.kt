package com.rusty.museecho.gadget

/**
 * Turns the raw [Link] state stream into "the connection just dropped"
 * and "it came back" events, once per drop. A drop only counts when the
 * gadget was connected, is paired, and is now trying to reconnect —
 * startup, pairing and token states never raise it. Pure, unit-tested;
 * the service feeds it every link change and acts on the events (a chime
 * and an on-screen bubble).
 */
class LinkWatch {
    enum class Event { NONE, DROPPED, RESTORED }

    private var wasConnected = false
    private var dropNotified = false

    fun onLink(link: Link, paired: Boolean): Event {
        if (link == Link.CONNECTED) {
            val restored = dropNotified
            wasConnected = true
            dropNotified = false
            return if (restored) Event.RESTORED else Event.NONE
        }
        if (link == Link.NOT_PAIRED || link == Link.NO_TOKEN) {
            wasConnected = false
            dropNotified = false
            return Event.NONE
        }
        // CONNECTING / RECONNECTING.
        if (wasConnected && paired && !dropNotified) {
            dropNotified = true
            return Event.DROPPED
        }
        return Event.NONE
    }
}
