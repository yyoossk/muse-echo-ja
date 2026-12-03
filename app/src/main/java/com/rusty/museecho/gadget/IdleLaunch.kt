package com.rusty.museecho.gadget

import android.os.Looper
import android.os.MessageQueue

/**
 * Run something when the main thread has nothing left to do
 * (round-8 lightweighting).
 *
 * The slideshow's prefetch decode is the user: it is pure
 * speculation (the next slide MIGHT be shown), so it must never
 * compete with interaction, playback or a transition for the main
 * thread's attention. Registering the work as an idle handler
 * means it starts only once the main queue drains — taps, frames
 * and playback callbacks all go first — and the decode itself
 * still runs on its background dispatcher once launched, exactly
 * as before. [post] returns the cancellation: a superseded or
 * consumed prefetch unregisters instead of firing later.
 */
object IdleLaunch {
    /** Register [block] to run once at the next main-queue idle; returns its cancel function. */
    fun post(block: () -> Unit): () -> Unit {
        val queue = Looper.getMainLooper().queue
        val handler = MessageQueue.IdleHandler {
            block()
            false // one-shot: unregister after firing
        }
        queue.addIdleHandler(handler)
        return { queue.removeIdleHandler(handler) }
    }
}
