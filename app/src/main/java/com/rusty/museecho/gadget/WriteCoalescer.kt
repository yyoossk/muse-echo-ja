package com.rusty.museecho.gadget

import java.util.concurrent.TimeUnit

/**
 * ONE shared scheduler for the JSON stores' coalesced writes
 * (round-10 lightweighting).
 *
 * Since round 3 every [com.rusty.museecho.integrations.JsonFileState]
 * store debounced its own write: the first update in a burst
 * scheduled a flush 1.5 s out on the shared pool, and a conversation
 * turn touching the history, the glance line and the notes inside
 * a second therefore still meant THREE scheduled wakeups (one per
 * store), each flushing one small file. Now every store registers
 * its pending write here, under its key, and a single scheduled
 * task flushes everything that is due when it fires — one wakeup
 * per burst, however many stores the burst touched.
 *
 * Semantics are exactly the per-store ones from round 3, moved:
 * the FIRST schedule for a key fixes its deadline (later schedules
 * for the same key inside the window only replace the action — a
 * store's flush reads its current value anyway, so the newest
 * action is the right one); [cancel] drops a pending write (a
 * store flushed by hand has nothing left to coalesce); an action
 * that throws never stops the others in the same batch.
 *
 * The scheduler and clock are injectable so the batching is
 * unit-testable without real time; production uses
 * [AppExecutors.scheduler], like the per-store scheduling did.
 */
class WriteCoalescer(
    private val scheduleTask: (delayMs: Long, task: () -> Unit) -> Unit = { delayMs, task ->
        AppExecutors.scheduler.schedule({ task() }, delayMs, TimeUnit.MILLISECONDS)
    },
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    private class Entry(val deadlineMs: Long, var action: () -> Unit)

    private val pending = LinkedHashMap<String, Entry>()
    private var taskScheduled = false

    /**
     * Register [action] to run at [delayMs] from now under [key].
     * True when this call created the entry (its deadline stands);
     * false when the key was already pending — the deadline is NOT
     * extended, only the action is refreshed.
     */
    @Synchronized
    fun schedule(key: String, delayMs: Long, action: () -> Unit): Boolean {
        val existing = pending[key]
        if (existing != null) {
            existing.action = action
            return false
        }
        pending[key] = Entry(nowMs() + delayMs.coerceAtLeast(0L), action)
        ensureTaskLocked()
        return true
    }

    /** Drop the pending write for [key], if any. True when one was dropped. */
    @Synchronized
    fun cancel(key: String): Boolean = pending.remove(key) != null

    /** How many stores have a write pending (tests/diagnostics). */
    @Synchronized
    fun pendingCount(): Int = pending.size

    /** Arm the single flush task for the earliest pending deadline. Caller holds the lock. */
    private fun ensureTaskLocked() {
        if (taskScheduled) return
        val earliest = pending.values.minOfOrNull { it.deadlineMs } ?: return
        taskScheduled = true
        scheduleTask(maxOf(0L, earliest - nowMs())) { fire() }
    }

    /** The one flush task: run everything due, then re-arm for whatever remains. */
    private fun fire() {
        val due: List<() -> Unit>
        synchronized(this) {
            taskScheduled = false
            val now = nowMs()
            val keys = pending.entries.filter { it.value.deadlineMs <= now }.map { it.key }
            due = keys.mapNotNull { key -> pending.remove(key)?.action }
            ensureTaskLocked()
        }
        // Actions run outside the lock: a flush may itself schedule
        // (a store updated by its own flush) without deadlocking.
        for (action in due) runCatching { action() }
    }

    companion object {
        /** The app-wide instance every store shares. */
        val shared = WriteCoalescer()
    }
}
