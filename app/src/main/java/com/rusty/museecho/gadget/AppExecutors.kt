package com.rusty.museecho.gadget

import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ThreadFactory
import java.util.concurrent.atomic.AtomicInteger

/**
 * The app's one shared background pool (round-3 lightweighting).
 *
 * Before this, features grew their own executors — the SenseVoice
 * model verifier had a private single-thread executor, and the
 * JSON stores would each have needed one for their coalesced writes.
 * Every extra pool is extra threads sitting resident on a 1 GB
 * device, plus thread-start cost paid per feature. Now the app's
 * deferred background jobs share this one scheduled pool: model
 * verification, store write flushing, and anything else that is
 * "run this later, off the caller's thread" goes here.
 *
 * Two things deliberately do NOT move here, because their threading
 * is a correctness property, not a preference: the BLE setup worker
 * (its operations must stay strictly serial and must not queue
 * behind unrelated jobs) and the camera analyser executor (CameraX
 * frame analysis drops frames when its thread is shared). The
 * coroutine [kotlinx.coroutines.Dispatchers.Default] pool the
 * services already share is likewise unchanged.
 *
 * Threads are daemons: a pending flush must never keep a dying
 * process alive.
 */
object AppExecutors {
    private val counter = AtomicInteger(0)

    private val factory = ThreadFactory { r ->
        Thread(r, "app-bg-${counter.incrementAndGet()}").apply { isDaemon = true }
    }

    /** Shared scheduler for deferred/coalesced background work. */
    val scheduler: ScheduledExecutorService =
        Executors.newScheduledThreadPool(2, factory)
}
