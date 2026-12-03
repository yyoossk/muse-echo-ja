package com.rusty.museecho.gadget

import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * The app's recent errors and crashes, kept in a small file so they survive
 * the crash itself; device.health reports them, so Muse (or a person asking
 * Muse) can tell when something on the Echo has gone wrong.
 *
 * Storage is append-only (round-4 lightweighting): one JSON string
 * per line (JSON Lines), and [add] appends its line instead of
 * re-encoding and rewriting the whole list the way the JSON-array
 * format did — an error recorded on the crash path now costs one
 * small append, not a full file rewrite. The file is rotated back
 * to the newest [MAX] entries when it grows past [ROTATE_BYTES]
 * (appends alone would otherwise let it grow a line per error
 * forever). Files written by older builds — a single JSON array —
 * are still read (parsed once, then migrated to lines by the next
 * rewrite), so an update never loses the record.
 */
class ErrorLog(private val file: File) {
    private val json = Json
    private val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    /**
     * The entries as last read or written. [add] used to re-read and
     * re-parse the file for every entry (round-2 lightweighting);
     * the file is now read once and kept here, written through on
     * every change so a crash still leaves the latest state behind.
     * The file's stamp is kept alongside: another instance (the
     * Setup error viewer) writing the file — a clear, say — is
     * noticed by the stamp changing, and the cache reloads.
     */
    private var cache: MutableList<String>? = null
    private var cacheStamp: Pair<Long, Long>? = null

    /** The loaded file was in the legacy whole-array format: the next [add] rewrites it as lines instead of appending. */
    private var legacyFormat = false

    /**
     * Entries recorded but not yet written to the file (round-7
     * lightweighting: write buffering). [add] used to append to the
     * file on every entry; an error burst — the same failure
     * retried across subsystems in the same second — paid a file
     * open + write + close per line. Entries now accumulate here
     * briefly and are written in one batch. The in-memory cache
     * ([load]) already holds every buffered entry, so reads in
     * this process see them immediately; only the file lags, and
     * never past a flush point:
     *
     *  - [FLUSH_COUNT] entries buffered, or [FLUSH_MS] elapsed
     *    since the last flush (both judged on the next [add]);
     *  - a SEVERE entry (a crash record — see [isSevere]) flushes
     *    immediately, in its own [add], before anything else can
     *    go wrong;
     *  - [flush] is called explicitly: GadgetService calls it when
     *    the service stops, and [clear] / [pruneOld] flush first
     *    so their rewrites start from a file that matches memory.
     *
     * A failed batch write never silently drops entries: the
     * batch is retried entry by entry (the old direct-write
     * path), and whatever still fails stays in [pending] for the
     * next flush attempt — and in the read cache either way.
     */
    private val pending = mutableListOf<String>()

    /** When the pending buffer last flushed (0 = never this run). */
    private var lastFlushMs = 0L

    private fun fileStamp(): Pair<Long, Long> = file.lastModified() to file.length()

    private fun storeCache(list: MutableList<String>) {
        cache = list
        cacheStamp = fileStamp()
    }

    @Synchronized
    fun add(message: String) {
        // What the user was just doing rides along (see LastContext), so a
        // reported error says where it happened, not just what it was.
        val context = runCatching { contextProvider?.invoke() }.getOrNull()
        val entry = "${stamp.format(Date())}  ${message.take(300)}" + (context?.let { " ｜ $it" } ?: "")
        val list = load()
        // An error storm (the same failure retried in a loop) writes
        // the same line over and over: one copy per DEDUPE_WINDOW_MS
        // is enough to know it happened, and the file stops churning.
        if (isDuplicate(list.lastOrNull(), entry, System.currentTimeMillis())) return
        val next = (list + entry).takeLast(MAX)
        storeCache(next.toMutableList())
        // Buffer the write (see [pending]): flush on the documented
        // bounds — the count, the elapsed time, or a severe entry.
        pending += entry
        val nowMs = System.currentTimeMillis()
        if (isSevere(entry) || pending.size >= FLUSH_COUNT ||
            (lastFlushMs > 0L && nowMs - lastFlushMs >= FLUSH_MS) ||
            legacyFormat || file.length() > ROTATE_BYTES
        ) {
            flushLocked()
        } else if (lastFlushMs == 0L) {
            lastFlushMs = nowMs
        }
        // Let the service react (the error cue sound, see ErrorCue). Best
        // effort only: this also runs on the crash path, on a dying thread.
        runCatching { onAdded?.invoke() }
    }

    /**
     * Write every buffered entry to the file now (see [pending]
     * for the flush points). Safe to call when nothing is pending.
     */
    @Synchronized
    fun flush() {
        flushLocked()
    }

    /** The batch write behind [flush] and [add]'s flush bounds; the caller holds the lock. */
    private fun flushLocked() {
        if (pending.isEmpty()) {
            lastFlushMs = System.currentTimeMillis()
            return
        }
        val batch = pending.toList()
        val all = load()
        val written = runCatching {
            if (legacyFormat || file.length() > ROTATE_BYTES) {
                // One-time migration off the array format, or the
                // size rotation: rewrite with just the kept entries.
                writeAll(all)
            } else {
                FileOutputStream(file, true).use { out ->
                    for (e in batch) out.write((encodeLine(e) + "\n").toByteArray(Charsets.UTF_8))
                }
            }
        }.isSuccess
        if (written) {
            pending.clear()
            lastFlushMs = System.currentTimeMillis()
            // Our own write changed the file: re-stamp the cache so
            // [load] keeps trusting it (the capped in-memory list)
            // instead of reloading the appended file wholesale —
            // the same re-stamp the integrated build performs.
            cacheStamp = fileStamp()
            return
        }
        // The batch failed: fall back to the old direct write, one
        // entry at a time. Whatever still fails stays buffered for
        // the next flush attempt — it is never silently dropped
        // (and it remains visible through [read] regardless).
        val remaining = mutableListOf<String>()
        for (e in batch) {
            val ok = runCatching {
                FileOutputStream(file, true).use { it.write((encodeLine(e) + "\n").toByteArray(Charsets.UTF_8)) }
            }.isSuccess
            if (!ok) remaining += e
        }
        pending.clear()
        pending.addAll(remaining)
        if (remaining.isEmpty()) {
            lastFlushMs = System.currentTimeMillis()
            cacheStamp = fileStamp()
        }
    }

    @Synchronized
    fun read(): List<String> = load().toList()

    private fun load(): MutableList<String> {
        val cached = cache
        if (cached != null && cacheStamp == fileStamp()) return cached
        val fresh = runCatching { parse(file.readText()) }.getOrDefault(emptyList()).toMutableList()
        storeCache(fresh)
        return fresh
    }

    /**
     * Parse a log file's text: JSON Lines (one encoded entry per
     * line; a line that doesn't decode is skipped, so a torn last
     * line from a crash mid-append costs that entry, not the log),
     * or the legacy single JSON array.
     */
    private fun parse(text: String): List<String> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptyList()
        if (trimmed.startsWith("[")) {
            val parsed = runCatching {
                json.decodeFromString(ListSerializer(String.serializer()), trimmed)
            }.getOrDefault(emptyList())
            legacyFormat = true
            return parsed
        }
        legacyFormat = false
        return trimmed.lines().mapNotNull { line ->
            runCatching { json.decodeFromString(String.serializer(), line) }.getOrNull()
        }
    }

    private fun encodeLine(entry: String): String = json.encodeToString(String.serializer(), entry)

    /** Rewrite the whole file with [entries], one per line (rotation, migration, prune, clear). */
    private fun writeAll(entries: List<String>) {
        file.writeText(entries.joinToString("") { encodeLine(it) + "\n" })
        legacyFormat = false
    }

    /** Forget everything recorded so far (the Setup error viewer's clear button). */
    @Synchronized
    fun clear() {
        // Buffered entries are forgotten with the rest: clearing
        // the buffer first keeps a later flush from resurrecting
        // what the user just cleared.
        pending.clear()
        runCatching { writeAll(emptyList()) }
        storeCache(mutableListOf())
    }

    /**
     * Drop entries older than [maxAgeMs] (30 days by default), so the log
     * stays about what's wrong now instead of growing stale history. An
     * entry whose leading timestamp can't be parsed is kept — never delete
     * what can't be dated. Returns how many entries went; the file is only
     * rewritten when something was dropped.
     */
    @Synchronized
    fun pruneOld(nowMs: Long, maxAgeMs: Long = THIRTY_DAYS_MS): Int {
        // Start from a file that matches memory (see [pending]).
        flushLocked()
        val entries = read()
        val cutoff = nowMs - maxAgeMs
        val kept = entries.filter { e -> entryTimeMs(e)?.let { it >= cutoff } ?: true }
        val dropped = entries.size - kept.size
        if (dropped > 0) {
            runCatching { writeAll(kept) }
            storeCache(kept.toMutableList())
        }
        return dropped
    }

    /**
     * Records uncaught exceptions before the process dies, and has the app
     * reopen itself shortly after, unless it crashed within the last minute
     * too (so a crash loop can't keep relaunching it).
     */
    fun installCrashHandler(context: android.content.Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            add("CRASH in ${thread.name}: ${e.javaClass.simpleName}: ${e.message} @ ${e.stackTrace.firstOrNull()}")
            runCatching { scheduleRelaunch(app) }
            previous?.uncaughtException(thread, e)
        }
    }

    companion object {
        /**
         * Where "what the user was just doing" comes from, wired once by
         * the service (GadgetState's LastContext). Null in tests and in the
         * Setup viewer (which only reads), where entries stay plain.
         */
        @Volatile
        var contextProvider: (() -> String?)? = null

        /**
         * Called after each entry is recorded, wired once by the service
         * (the error cue sound). Null in tests and in the Setup viewer,
         * which only reads.
         */
        @Volatile
        var onAdded: (() -> Unit)? = null

        /** Kept entries (round-2 lightweighting: was 25). */
        const val MAX = 15

        /** Past this size an [add] rotates the file back to the kept entries instead of appending. */
        const val ROTATE_BYTES = 32 * 1024L

        /** The same entry inside this window is recorded once (see [isDuplicate]). */
        const val DEDUPE_WINDOW_MS = 10_000L

        /** Buffered entries that trigger a batch write (see [add]). */
        const val FLUSH_COUNT = 5

        /** Elapsed time since the last flush that triggers a batch write, judged on the next [add]. */
        const val FLUSH_MS = 3_000L

        /**
         * Whether an entry is severe enough to flush the buffer
         * immediately: a crash record (the crash handler's entries
         * carry "CRASH"), which must reach the file before the
         * process dies, not after a batching bound.
         */
        fun isSevere(entry: String): Boolean = entry.contains("CRASH")

        const val THIRTY_DAYS_MS = 30L * 24 * 3600_000L
        private const val RELAUNCH_GAP_MS = 60_000L

        /**
         * Whether [entry] repeats [last] closely enough in time to be
         * the same failure happening again: same text after the
         * leading timestamp, and [last] no older than
         * [DEDUPE_WINDOW_MS] at [nowMs]. Unparseable stamps are never
         * duplicates — an undatable entry is always kept.
         */
        fun isDuplicate(last: String?, entry: String, nowMs: Long): Boolean {
            if (last == null) return false
            val lastTime = entryTimeMs(last) ?: return false
            if (nowMs - lastTime > DEDUPE_WINDOW_MS) return false
            return last.substring(19) == entry.substring(19)
        }

        private val STAMP_FORMAT = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

        /** The epoch ms of an entry's leading "yyyy-MM-dd HH:mm:ss" stamp, or null when it has none. */
        fun entryTimeMs(entry: String): Long? {
            if (entry.length < 19) return null
            return runCatching { synchronized(STAMP_FORMAT) { STAMP_FORMAT.parse(entry.substring(0, 19)) } }.getOrNull()?.time
        }

        /** Reopen the app in two seconds, at most once a minute. */
        fun scheduleRelaunch(context: android.content.Context) {
            val prefs = context.getSharedPreferences("museecho", android.content.Context.MODE_PRIVATE)
            val now = System.currentTimeMillis()
            if (now - prefs.getLong("last_crash_relaunch", 0) < RELAUNCH_GAP_MS) return
            prefs.edit().putLong("last_crash_relaunch", now).commit()
            val intent = android.content.Intent(context, com.rusty.museecho.MainActivity::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            val pending = android.app.PendingIntent.getActivity(context, 7, intent,
                android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
            context.getSystemService(android.app.AlarmManager::class.java)
                .set(android.app.AlarmManager.RTC, now + 2_000, pending)
        }
    }

}
