package com.rusty.museecho.gadget

/**
 * A fixed ring of pre-allocated audio chunks (round-3 lightweighting):
 * the wake-word listener's pre-roll. The listener keeps the last few
 * 100 ms chunks of room sound so a wake phrase's beginning isn't
 * clipped when the volume gate opens — it used to store a fresh
 * `copyOf` of every chunk it heard, all day long: an allocation (and
 * a copy) ten times a second, forever, on the device's weakest CPU.
 *
 * This ring allocates its [capacity] buffers once, at construction.
 * [push] copies the incoming chunk into the next slot and returns
 * the evicted slot's previous content count via [size]; steady-state
 * listening allocates nothing. Chunks shorter than the slot (a short
 * read) are length-tracked per slot, so [forEachInOrder] replays
 * exactly what was pushed, oldest first.
 *
 * Not thread-safe: the wake listener's single worker thread owns it,
 * as it owned the deque before.
 */
class ChunkRing(capacity: Int, private val chunkBytes: Int) {
    private val slots: Array<ByteArray>
    private val lengths: IntArray

    /** Slot the next [push] writes into. */
    private var head = 0

    /** Chunks currently held (≤ capacity). */
    var size: Int = 0
        private set

    init {
        require(capacity > 0) { "capacity must be positive" }
        require(chunkBytes > 0) { "chunkBytes must be positive" }
        slots = Array(capacity) { ByteArray(chunkBytes) }
        lengths = IntArray(capacity)
    }

    val capacity: Int get() = slots.size

    /** Copy [bytes] (its first [length] bytes) into the next slot, evicting the oldest chunk when full. */
    fun push(bytes: ByteArray, length: Int) {
        val n = minOf(length, chunkBytes, bytes.size)
        if (n <= 0) return
        System.arraycopy(bytes, 0, slots[head], 0, n)
        lengths[head] = n
        head = (head + 1) % slots.size
        if (size < slots.size) size++
    }

    /** Replay the held chunks oldest-first: (buffer, length). The buffer is the ring's own — copy if it must outlive the next [push]. */
    fun forEachInOrder(action: (ByteArray, Int) -> Unit) {
        if (size == 0) return
        val start = if (size < slots.size) 0 else head
        for (k in 0 until size) {
            val i = (start + k) % slots.size
            action(slots[i], lengths[i])
        }
    }

    /** The held chunks as fresh copies, oldest first (tests and one-off replays). */
    fun snapshot(): List<ByteArray> {
        val out = ArrayList<ByteArray>(size)
        forEachInOrder { buf, n -> out.add(buf.copyOf(n)) }
        return out
    }

    /**
     * The held chunks joined into ONE fresh array, oldest first
     * (round-8 lightweighting): the wake handoff used to go
     * through [snapshot] and then copy every chunk a second time
     * into the joined array — two full copies of the pre-roll for
     * every wake. This writes each chunk exactly once.
     */
    fun copyOut(): ByteArray {
        var total = 0
        forEachInOrder { _, n -> total += n }
        val out = ByteArray(total)
        var pos = 0
        forEachInOrder { buf, n ->
            System.arraycopy(buf, 0, out, pos, n)
            pos += n
        }
        return out
    }

    fun clear() {
        head = 0
        size = 0
        lengths.fill(0)
    }
}
