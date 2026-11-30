package com.rusty.museecho.gadget

import java.io.File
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
 */
class ErrorLog(private val file: File) {
    private val json = Json
    private val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    @Synchronized
    fun add(message: String) {
        // What the user was just doing rides along (see LastContext), so a
        // reported error says where it happened, not just what it was.
        val context = runCatching { contextProvider?.invoke() }.getOrNull()
        val entry = "${stamp.format(Date())}  ${message.take(300)}" + (context?.let { " ｜ $it" } ?: "")
        val list = (read() + entry).takeLast(MAX)
        runCatching { file.writeText(json.encodeToString(ListSerializer(String.serializer()), list)) }
        // Let the service react (the error cue sound, see ErrorCue). Best
        // effort only: this also runs on the crash path, on a dying thread.
        runCatching { onAdded?.invoke() }
    }

    @Synchronized
    fun read(): List<String> = runCatching {
        json.decodeFromString(ListSerializer(String.serializer()), file.readText())
    }.getOrDefault(emptyList())

    /** Forget everything recorded so far (the Setup error viewer's clear button). */
    @Synchronized
    fun clear() {
        runCatching { file.writeText(json.encodeToString(ListSerializer(String.serializer()), emptyList())) }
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
        val entries = read()
        val cutoff = nowMs - maxAgeMs
        val kept = entries.filter { e -> entryTimeMs(e)?.let { it >= cutoff } ?: true }
        val dropped = entries.size - kept.size
        if (dropped > 0) {
            runCatching { file.writeText(json.encodeToString(ListSerializer(String.serializer()), kept)) }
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

        const val MAX = 25
        const val THIRTY_DAYS_MS = 30L * 24 * 3600_000L
        private const val RELAUNCH_GAP_MS = 60_000L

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
