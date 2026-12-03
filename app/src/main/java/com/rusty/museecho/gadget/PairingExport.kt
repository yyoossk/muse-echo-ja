package com.rusty.museecho.gadget

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.rusty.museecho.protocol.Store
import java.io.File
import kotlinx.coroutines.withContext

/**
 * Write this device's pairing state to a folder the user picks (SAF), so a
 * pairing finished on one device can be moved to another whose Bluetooth
 * cannot host the pairing itself (e.g. a ROM that refuses to open a GATT
 * server). The files keep their exact names — `identity.json`,
 * `pairing.json`, `sdk_token` — because the receiving side already picks
 * up files with those names from its external files dir at startup
 * (GadgetService.importDroppedFiles) and the Linux SDK uses the same
 * layout. These files ARE the pairing keys: whoever holds them can act as
 * this gadget, and the same set must not run on two devices at once.
 *
 * The file-set logic is pure and unit-tested; the SAF plumbing around it
 * follows ModelBackup's pattern and is not.
 */
object PairingExport {
    /** The pairing-state filenames, in export order. */
    val FILE_NAMES: List<String> = listOf(Store.IDENTITY_FILE, Store.PAIRING_FILE, Store.SDK_TOKEN_FILE)

    /** The pairing-state files that exist in [dir] (the app's filesDir), in export order. */
    fun stateFiles(dir: File): List<File> = FILE_NAMES.map { File(dir, it) }.filter { it.isFile }

    // -- SAF plumbing (mirrors ModelBackup) --------------------------------

    private data class Child(val docId: String, val name: String, val isDir: Boolean)

    private fun children(context: Context, treeUri: Uri, parentDocId: String): List<Child> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val out = mutableListOf<Child>()
        context.contentResolver.query(
            uri,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
            ),
            null, null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                out += Child(
                    c.getString(0),
                    c.getString(1) ?: "",
                    c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR,
                )
            }
        }
        return out
    }

    private fun docUri(treeUri: Uri, docId: String): Uri =
        DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)

    /** Find (or create) a child file, deleting any same-named one first so the copy is whole. */
    private fun ensureFile(context: Context, treeUri: Uri, parentDocId: String, name: String): Uri {
        children(context, treeUri, parentDocId).firstOrNull { it.name == name && !it.isDir }?.let {
            DocumentsContract.deleteDocument(context.contentResolver, docUri(treeUri, it.docId))
        }
        return DocumentsContract.createDocument(
            context.contentResolver, docUri(treeUri, parentDocId),
            "application/octet-stream", name,
        ) ?: error("ファイルを作れませんでした")
    }

    /**
     * Copy the pairing-state files from the app's filesDir into [treeUri],
     * directly under the picked folder with their exact names. Returns the
     * written file names and an error message (null on success). When no
     * pairing state exists yet, nothing is written and the error says so.
     */
    suspend fun export(context: Context, treeUri: Uri): Pair<List<String>, String?> =
        withContext(AppExecutors.storeIo) { // store/copy work: capped parallelism (round-11, see AppExecutors)
            val appCtx = context.applicationContext
            val sources = stateFiles(appCtx.filesDir)
            if (sources.isEmpty()) {
                return@withContext emptyList<String>() to
                    "まだ書き出すペアリング情報がありません。先にこの端末でペアリングしてください。"
            }
            try {
                val rootId = DocumentsContract.getTreeDocumentId(treeUri)
                val written = mutableListOf<String>()
                for (source in sources) {
                    val fileUri = ensureFile(appCtx, treeUri, rootId, source.name)
                    appCtx.contentResolver.openOutputStream(fileUri, "wt")?.use { out ->
                        source.inputStream().buffered().use { it.copyTo(out) }
                    } ?: error("ファイルを開けませんでした")
                    written += source.name
                }
                GadgetState.log("ペアリング情報を書き出しました（${written.joinToString("、")}）")
                written to null
            } catch (e: Exception) {
                emptyList<String>() to "ペアリング情報の書き出しに失敗しました： ${e.message ?: "不明なエラー"}"
            }
        }
}
