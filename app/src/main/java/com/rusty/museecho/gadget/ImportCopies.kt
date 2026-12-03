package com.rusty.museecho.gadget

import java.io.File

/**
 * Batched display-copy generation for imported photos (round-9
 * lightweighting). [PhotoFrame.add] used to decode the just-saved
 * photo and write its display-sized copy inline, on the import's
 * own thread — the import's caller waited for a full decode that
 * has nothing to do with saving the file. Imports now enqueue the
 * photo here and return; a single drain on the shared background
 * pool generates the copies in order, best-effort per photo (the
 * slideshow's first-display fallback still covers any photo whose
 * copy generation failed, exactly as before).
 *
 * [CopyQueue] is the pure, unit-tested core: enqueueing dedupes by
 * absolute path, and draining is FIFO and empties the queue.
 */
class CopyQueue {
    private val queue = ArrayDeque<File>()
    private val queued = HashSet<String>()

    /** Add [photo] unless its absolute path is already queued. True when it was added. */
    @Synchronized
    fun enqueue(photo: File): Boolean {
        if (!queued.add(photo.absolutePath)) return false
        queue.addLast(photo)
        return true
    }

    /** Take every queued photo out, oldest first; the queue is empty afterwards. */
    @Synchronized
    fun drain(): List<File> {
        val out = queue.toList()
        queue.clear()
        queued.clear()
        return out
    }

    /** How many photos are waiting. */
    @Synchronized
    fun size(): Int = queue.size
}

/** The import path's facade over one shared [CopyQueue] (see the class doc above). */
object ImportCopies {
    private val queue = CopyQueue()

    @Volatile
    private var drainScheduled = false

    /**
     * Queue [photo] (saved under the frame by an import) for
     * display-copy generation into [cacheDir]; returns immediately.
     * One drain runs at a time on the shared pool; it loops until
     * the queue is empty, so photos enqueued while it runs are
     * picked up by the same drain.
     */
    fun enqueue(cacheDir: File, photo: File) {
        if (!queue.enqueue(photo)) return
        synchronized(this) {
            if (drainScheduled) return
            drainScheduled = true
        }
        AppExecutors.scheduler.execute {
            try {
                while (true) {
                    val batch = queue.drain()
                    if (batch.isEmpty()) {
                        // Stop only when the queue is still empty
                        // with the flag ours to clear: a photo
                        // enqueued in the gap is drained by this
                        // same run instead of being stranded.
                        val done = synchronized(this) {
                            if (queue.size() == 0) {
                                drainScheduled = false
                                true
                            } else {
                                false
                            }
                        }
                        if (done) break else continue
                    }
                    for (p in batch) {
                        runCatching { SlideCopies.generateCopy(cacheDir, p) }
                    }
                }
            } finally {
                synchronized(this) { drainScheduled = false }
            }
        }
    }
}
