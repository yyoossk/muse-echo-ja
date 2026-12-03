package com.rusty.museecho.update

import android.content.Context
import com.rusty.museecho.BuildConfig
import com.rusty.museecho.integrations.EchoBackup
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A safety net for app updates: right before an update is downloaded and
 * installed, the settings (the full [EchoBackup] payload — the same one
 * the hub backup and the file export use) are written to a file in the
 * app's private folder. If an update ever goes wrong, the pre-update
 * state is still on the device to restore from (設定 → バックアップ →
 * ファイルから読み込み can read the same JSON). Only the newest [KEEP]
 * are kept. Saving never blocks the update: any failure is swallowed and
 * reported as false. The naming/pruning logic is pure and unit-tested.
 */
object PreUpdateBackup {
    const val KEEP = 3
    private const val PREFIX = "pre-update-backup-"

    fun fileName(nowMs: Long): String =
        PREFIX + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(nowMs)) + ".json"

    /** Of [names], the pre-update backups to delete so the newest [keep] stay. Other files are never listed. */
    fun pruneCandidates(names: List<String>, keep: Int = KEEP): List<String> =
        com.rusty.museecho.integrations.ArchiveRetention.deletionsByName(names, keep) {
            it.startsWith(PREFIX) && it.endsWith(".json")
        }

    /** Write the current settings into the private folder and prune old ones. True when written. */
    fun save(context: Context): Boolean = runCatching {
        val dir = context.filesDir
        val payload = EchoBackup.collect(context, BuildConfig.VERSION_NAME)
        File(dir, fileName(System.currentTimeMillis())).writeText(payload)
        val names = dir.list()?.toList().orEmpty()
        pruneCandidates(names).forEach { runCatching { File(dir, it).delete() } }
        true
    }.getOrDefault(false)
}
