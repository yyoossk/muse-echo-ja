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
        Executors.newScheduledThreadPool(AppExecutorPolicy.poolSize(Runtime.getRuntime().availableProcessors(), 0), factory)

    /**
     * The coroutine dispatcher for store/copy work (round-11
     * lightweighting): file copies and store reads/writes that used
     * to fan out over the whole [kotlinx.coroutines.Dispatchers.IO]
     * pool (64 threads) now share a view capped at
     * [AppExecutorPolicy.STORE_PARALLELISM] concurrent operations —
     * on the Echo's storage, more parallel copies than that only
     * thrash the card. Deliberately NOT used by the segmented model
     * download (its parallelism is its speed) or by network fetches.
     */
    val storeIo: kotlinx.coroutines.CoroutineDispatcher =
        kotlinx.coroutines.Dispatchers.IO.limitedParallelism(AppExecutorPolicy.STORE_PARALLELISM)

    /**
     * Re-size the pool for this device (round-8 lightweighting,
     * see [AppExecutorPolicy]): called once from the service's
     * startup with the device's memory class, which the object
     * initializer above cannot see. Growing is immediate;
     * shrinking lets running tasks finish (the pool only ever
     * shrinks toward the policy's floor of 2, and idle threads
     * retire on their own).
     */
    fun install(memoryClassMb: Int) {
        val target = AppExecutorPolicy.poolSize(Runtime.getRuntime().availableProcessors(), memoryClassMb)
        runCatching { (scheduler as? java.util.concurrent.ScheduledThreadPoolExecutor)?.corePoolSize = target }
    }
}

/**
 * How many threads the shared background pool gets (round-8
 * lightweighting).
 *
 * The pool was a fixed 2. Its jobs are waits and small deferred
 * writes (store flushes, model verification hashing, DNS
 * warming) — never CPU-bound batches — so the size follows the
 * device loosely: the floor of 2 everywhere (a flush must never
 * queue behind a long verification), one more on a many-core
 * roomy device where background work genuinely overlaps, and a
 * hard cap of 4 — past that, extra resident threads on a 1 GB
 * device cost more than the parallelism is worth.
 *
 * Pure and unit-tested.
 */
object AppExecutorPolicy {
    const val MIN_THREADS = 2
    const val MAX_THREADS = 4

    /** Concurrent store/copy operations on [AppExecutors.storeIo] (round-11 lightweighting). */
    const val STORE_PARALLELISM = 2

    fun poolSize(cores: Int, memoryClassMb: Int): Int {
        var size = MIN_THREADS
        if (cores >= 8 && memoryClassMb >= 256) size = 3
        if (cores >= 8 && memoryClassMb >= 512) size = 4
        return size.coerceIn(MIN_THREADS, MAX_THREADS)
    }
}
