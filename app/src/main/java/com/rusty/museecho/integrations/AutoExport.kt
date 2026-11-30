package com.rusty.museecho.integrations

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.rusty.museecho.BuildConfig
import com.rusty.museecho.gadget.GadgetState
import com.rusty.museecho.gadget.Prefs
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** How often Setup's automatic file export runs. Stored by [Enum.name] in Prefs. */
enum class AutoExportFreq(val label: String, val intervalMs: Long) {
    OFF("なし", 0L),
    DAILY("毎日", 24 * 60 * 60_000L),
    WEEKLY("毎週", 7 * 24 * 60 * 60_000L);

    companion object {
        fun fromName(name: String?): AutoExportFreq =
            entries.firstOrNull { it.name == name } ?: OFF
    }
}

/**
 * The scheduled version of Setup's manual file export: the same
 * [EchoBackup] payload the settings page writes by hand, written into a
 * folder the user picked once (an SAF tree with a persisted write
 * permission), on the 毎日/毎週 cadence they picked. The service watchdog
 * calls [runIfDue] every minute; it is a cheap no-op until an export is
 * due, and a failure only ever lands in the log — it must never disturb
 * the service.
 */
object AutoExport {
    /** After any try, wait this long before trying (and logging) again, so
     * a broken destination isn't retried on every watchdog tick. */
    internal const val RETRY_GAP_MS = 60 * 60_000L

    /**
     * The due-check, kept pure for tests. Due when a frequency and a folder
     * are set and the interval has passed since the last success (never
     * exported = due) — but never within [RETRY_GAP_MS] of the last try,
     * success or failure.
     */
    fun isDue(
        freq: AutoExportFreq,
        hasFolder: Boolean,
        lastMs: Long,
        lastTryMs: Long,
        nowMs: Long,
    ): Boolean {
        if (freq == AutoExportFreq.OFF || !hasFolder) return false
        if (lastTryMs > 0L && nowMs - lastTryMs < RETRY_GAP_MS) return false
        if (lastMs <= 0L) return true
        return nowMs - lastMs >= freq.intervalMs
    }

    /** The file name each export lands under inside the chosen folder. */
    fun fileName(nowMs: Long): String =
        "muse-echo-backup-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date(nowMs)) + ".json"

    /**
     * Generation management, kept pure for tests: of the files in the
     * export folder, the ones to delete so only the newest [keep] exports
     * remain. Only this feature's own names count (timestamped, so sorting
     * by name sorts by age); anything else in the folder is never touched.
     */
    fun pruneCandidates(names: List<String>, keep: Int): List<String> {
        val ours = names.filter { it.startsWith("muse-echo-backup-") && it.endsWith(".json") }
            .sortedDescending()
        return ours.drop(keep.coerceAtLeast(1))
    }

    /** Delete the exports [pruneCandidates] selects from the picked folder. */
    private fun pruneOldExports(context: Context, treeUri: Uri, keep: Int) {
        runCatching {
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
                treeUri, DocumentsContract.getTreeDocumentId(treeUri))
            val found = mutableListOf<Pair<String, String>>() // document id to display name
            context.contentResolver.query(
                childrenUri,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                ),
                null, null, null,
            )?.use { c ->
                while (c.moveToNext()) found += c.getString(0) to (c.getString(1) ?: "")
            }
            val doomed = pruneCandidates(found.map { it.second }, keep).toSet()
            var removed = 0
            for ((docId, name) in found) {
                if (name !in doomed) continue
                val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                if (runCatching { DocumentsContract.deleteDocument(context.contentResolver, docUri) }
                        .getOrDefault(false)
                ) removed++
            }
            if (removed > 0) {
                GadgetState.log("古い自動書き出しを${removed}件消しました（新しい${keep}件を残します）")
            }
        }
    }

    /** The picked folder's display name, for Setup; null when unresolvable. */
    fun folderName(context: Context, treeUriString: String): String? = runCatching {
        val treeUri = Uri.parse(treeUriString)
        val docUri = DocumentsContract.buildDocumentUriUsingTree(
            treeUri, DocumentsContract.getTreeDocumentId(treeUri))
        context.contentResolver.query(
            docUri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null,
        )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()

    /** Run one export if due; see the class doc. Never throws. */
    fun runIfDue(context: Context) {
        val prefs = Prefs(context)
        val treeUriString = prefs.autoExportTreeUri
        val now = System.currentTimeMillis()
        if (!isDue(
                prefs.autoExportFreq, treeUriString.isNotBlank(),
                prefs.autoExportLastMs, prefs.autoExportLastTryMs, now,
            )
        ) return
        prefs.autoExportLastTryMs = now
        runCatching {
            val treeUri = Uri.parse(treeUriString)
            val writable = context.contentResolver.persistedUriPermissions
                .any { it.uri == treeUri && it.isWritePermission }
            check(writable) { "保存先フォルダへの書き込み許可がありません" }
            val parent = DocumentsContract.buildDocumentUriUsingTree(
                treeUri, DocumentsContract.getTreeDocumentId(treeUri))
            val name = fileName(now)
            val doc = DocumentsContract.createDocument(
                context.contentResolver, parent, "application/json", name)
                ?: error("ファイルを作成できませんでした")
            // The same payload as the manual file export in Setup.
            val json = EchoBackup.collect(context, BuildConfig.VERSION_NAME)
            context.contentResolver.openOutputStream(doc)?.use {
                it.write(json.toByteArray(Charsets.UTF_8))
            } ?: error("ファイルを開けませんでした")
            prefs.autoExportLastMs = now
            GadgetState.log("設定を自動で書き出しました（$name）")
            pruneOldExports(context, treeUri, prefs.autoExportKeep)
        }.onFailure {
            GadgetState.log("設定の自動書き出しに失敗しました： ${it.message ?: "不明なエラー"}")
        }
    }
}
