package com.rusty.museecho.gadget

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * A copy of the downloaded models in a folder the user picks (SAF):
 * reinstalling the app wipes both model dirs, and re-downloading is
 * 48 MB of wake model plus 158 MB of voice pack. With a backup in a
 * folder that survives the reinstall, one tap puts them back.
 *
 * Layout inside the picked folder:
 *   muse-echo-models/manifest.json   (paths + sizes, see [Entry])
 *   muse-echo-models/wake/…          (the Vosk model dir's contents)
 *   muse-echo-models/tts/<voice>/…   (the built-in voice pack's files)
 *
 * The manifest is the contract: restore trusts only what it lists,
 * checks the restored models are complete (the same required-parts
 * lists the startup check uses), and swaps directories only after the
 * staging copy verifies — a half-copied backup never replaces a
 * working model. The path/manifest logic is pure and unit-tested; the
 * SAF plumbing around it is not.
 */
object ModelBackup {
    const val FOLDER_NAME = "muse-echo-models"
    const val MANIFEST_NAME = "manifest.json"

    /** One backed-up file: its path relative to the backup folder, and its size. */
    data class Entry(val path: String, val bytes: Long)

    private const val WAKE_PREFIX = "wake/"
    private const val TTS_PREFIX = "tts/"

    /** Every file under both model dirs, as backup-relative entries. */
    fun collectEntries(wakeDir: File, ttsVoiceDir: File): List<Entry> {
        val out = mutableListOf<Entry>()
        fun walk(base: File, prefix: String) {
            if (!base.isDirectory) return
            base.walkTopDown().filter { it.isFile }.forEach { f ->
                val rel = f.relativeTo(base).invariantSeparatorsPath
                out += Entry(prefix + rel, f.length())
            }
        }
        walk(wakeDir, WAKE_PREFIX)
        walk(ttsVoiceDir, TTS_PREFIX + ttsVoiceDir.name + "/")
        return out.sortedBy { it.path }
    }

    fun encodeManifest(entries: List<Entry>): String {
        val root = buildJsonObject {
            put("files", JsonArray(entries.map { e ->
                buildJsonObject {
                    put("path", e.path)
                    put("bytes", e.bytes)
                }
            }))
        }
        return root.toString()
    }

    /** The manifest's entries, or null when the text isn't one of ours. */
    fun decodeManifest(json: String): List<Entry>? = runCatching {
        val root = Json.parseToJsonElement(json) as? JsonObject ?: return null
        val files = root["files"] as? JsonArray ?: return null
        files.map { item ->
            val obj = item as? JsonObject ?: return null
            val path = (obj["path"] as? JsonPrimitive)?.content ?: return null
            val bytes = (obj["bytes"] as? JsonPrimitive)?.content?.toLongOrNull() ?: return null
            // Nothing outside the two model areas, and no escaping them.
            if (!path.startsWith(WAKE_PREFIX) && !path.startsWith(TTS_PREFIX)) return null
            if (path.split('/').any { it == ".." || it.isEmpty() }) return null
            Entry(path, bytes)
        }
    }.getOrNull()

    /**
     * Which models the manifest leaves incomplete, as display names
     * (empty = both complete). Wake parts are directories (any file
     * under them counts); TTS parts are the pack's top-level files.
     */
    fun missingModels(entries: List<Entry>): List<String> {
        val missing = mutableListOf<String>()
        val wakePaths = entries.map { it.path }.filter { it.startsWith(WAKE_PREFIX) }
        if (wakePaths.isNotEmpty() &&
            WakeModel.REQUIRED_PARTS.any { part -> wakePaths.none { it.startsWith("$WAKE_PREFIX$part/") } }
        ) {
            missing += "ウェイクワードのモデル"
        }
        val ttsPaths = entries.map { it.path }.filter { it.startsWith(TTS_PREFIX) }
        if (ttsPaths.isNotEmpty() &&
            TtsModel.REQUIRED.any { req -> ttsPaths.none { it.substringAfterLast('/') == req } }
        ) {
            missing += "内蔵音声のモデル"
        }
        return missing
    }

    // -- SAF plumbing ----------------------------------------------------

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

    /** Find (or create) a child directory; returns its document id. */
    private fun ensureDir(context: Context, treeUri: Uri, parentDocId: String, name: String): String {
        children(context, treeUri, parentDocId).firstOrNull { it.name == name && it.isDir }?.let { return it.docId }
        val created = DocumentsContract.createDocument(
            context.contentResolver, docUri(treeUri, parentDocId),
            DocumentsContract.Document.MIME_TYPE_DIR, name,
        ) ?: error("フォルダを作れませんでした")
        return DocumentsContract.getDocumentId(created)
    }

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
     * Copy both model dirs into [treeUri] under [FOLDER_NAME]. Returns
     * null on success, else a Japanese error message.
     */
    suspend fun backup(context: Context, treeUri: Uri): String? = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        try {
            val wakeDir = WakeModel.dir(appCtx)
            val ttsDir = TtsModel.dir(appCtx, Prefs(appCtx).builtinVoice)
            val entries = collectEntries(wakeDir, ttsDir)
            if (entries.isEmpty()) {
                return@withContext "控えるモデルがありません。先にモデルをダウンロードしてください"
            }
            val rootId = DocumentsContract.getTreeDocumentId(treeUri)
            val folderId = ensureDir(appCtx, treeUri, rootId, FOLDER_NAME)
            val dirCache = mutableMapOf<String, String>() // relative dir path -> doc id
            fun parentIdFor(path: String): String {
                val segments = path.split('/').dropLast(1)
                var id = folderId
                var acc = ""
                for (seg in segments) {
                    acc = if (acc.isEmpty()) seg else "$acc/$seg"
                    id = dirCache.getOrPut(acc) { ensureDir(appCtx, treeUri, id, seg) }
                }
                return id
            }
            for (entry in entries) {
                val source = when {
                    entry.path.startsWith(WAKE_PREFIX) -> File(wakeDir, entry.path.removePrefix(WAKE_PREFIX))
                    else -> File(ttsDir, entry.path.removePrefix(TTS_PREFIX).substringAfter('/'))
                }
                if (!source.isFile) continue
                val fileUri = ensureFile(appCtx, treeUri, parentIdFor(entry.path), entry.path.substringAfterLast('/'))
                appCtx.contentResolver.openOutputStream(fileUri, "wt")?.use { out ->
                    source.inputStream().buffered().use { it.copyTo(out) }
                } ?: error("ファイルを開けませんでした")
            }
            val manifestUri = ensureFile(appCtx, treeUri, folderId, MANIFEST_NAME)
            appCtx.contentResolver.openOutputStream(manifestUri, "wt")?.use { out ->
                out.write(encodeManifest(entries).toByteArray(Charsets.UTF_8))
            } ?: error("ファイルを開けませんでした")
            GadgetState.log("モデルをフォルダに控えました（${entries.size}ファイル）")
            null
        } catch (e: Exception) {
            "モデルの控えに失敗しました： ${e.message ?: "不明なエラー"}"
        }
    }

    /**
     * Restore the models from [treeUri] (the picked folder may be the
     * backup folder itself or its parent). Staging first, completeness
     * check, then swap — see the class doc. Returns null on success.
     */
    suspend fun restore(context: Context, treeUri: Uri): String? = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val staging = File(appCtx.cacheDir, "model-restore")
        try {
            val rootId = DocumentsContract.getTreeDocumentId(treeUri)
            // The manifest sits either directly in the picked folder or
            // in the muse-echo-models subfolder.
            var folderId = rootId
            if (children(appCtx, treeUri, rootId).none { it.name == MANIFEST_NAME && !it.isDir }) {
                folderId = children(appCtx, treeUri, rootId)
                    .firstOrNull { it.name == FOLDER_NAME && it.isDir }?.docId
                    ?: return@withContext "控えが見つかりませんでした（$MANIFEST_NAME がありません）"
            }
            val manifestChild = children(appCtx, treeUri, folderId)
                .firstOrNull { it.name == MANIFEST_NAME && !it.isDir }
                ?: return@withContext "控えが見つかりませんでした（$MANIFEST_NAME がありません）"
            val manifestText = appCtx.contentResolver.openInputStream(docUri(treeUri, manifestChild.docId))
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                ?: return@withContext "控えを読み取れませんでした"
            val entries = decodeManifest(manifestText)
                ?: return@withContext "控えの内容が読み取れませんでした"
            if (entries.isEmpty()) return@withContext "控えにモデルが入っていませんでした"
            val incomplete = missingModels(entries)
            if (incomplete.isNotEmpty()) {
                return@withContext "控えが完全ではありません（${incomplete.joinToString("、")}）"
            }
            // Copy everything into staging, resolving each path segment.
            if (staging.exists()) staging.deleteRecursively()
            staging.mkdirs()
            val dirIdCache = mutableMapOf<String, String>()
            fun childId(parentPath: String, name: String, wantDir: Boolean): String? {
                val parentId = if (parentPath.isEmpty()) folderId else dirIdCache[parentPath] ?: return null
                return children(appCtx, treeUri, parentId).firstOrNull { it.name == name && it.isDir == wantDir }?.docId
            }
            for (entry in entries) {
                val segments = entry.path.split('/')
                var acc = ""
                var ok = true
                for (seg in segments.dropLast(1)) {
                    val next = if (acc.isEmpty()) seg else "$acc/$seg"
                    if (next !in dirIdCache) {
                        val id = childId(acc, seg, wantDir = true)
                        if (id == null) {
                            ok = false
                            break
                        }
                        dirIdCache[next] = id
                    }
                    acc = next
                }
                if (!ok) return@withContext "控えのファイルが見つかりませんでした（${entry.path}）"
                val fileId = childId(acc, segments.last(), wantDir = false)
                    ?: return@withContext "控えのファイルが見つかりませんでした（${entry.path}）"
                val outFile = File(staging, entry.path)
                outFile.parentFile?.mkdirs()
                appCtx.contentResolver.openInputStream(docUri(treeUri, fileId))?.use { input ->
                    outFile.outputStream().use { input.copyTo(it) }
                } ?: return@withContext "控えのファイルが開けませんでした（${entry.path}）"
                if (outFile.length() != entry.bytes) {
                    return@withContext "控えのファイルの大きさが一致しませんでした（${entry.path}）"
                }
            }
            // Swap each model into place.
            val stagedWake = File(staging, "wake")
            if (stagedWake.isDirectory) {
                val target = WakeModel.dir(appCtx)
                if (ModelCheck.isCorrupt(stagedWake.list()?.toSet().orEmpty(), WakeModel.REQUIRED_PARTS)) {
                    return@withContext "戻したウェイクワードのモデルが完全ではありませんでした"
                }
                if (target.exists()) target.deleteRecursively()
                if (!stagedWake.renameTo(target)) {
                    stagedWake.copyRecursively(target, overwrite = true)
                }
            }
            val stagedTts = File(staging, "tts")
            val voiceDirName = stagedTts.listFiles()?.firstOrNull { it.isDirectory }?.name
            if (stagedTts.isDirectory && voiceDirName != null) {
                val stagedVoice = File(stagedTts, voiceDirName)
                if (ModelCheck.isCorrupt(stagedVoice.list()?.toSet().orEmpty(), TtsModel.REQUIRED)) {
                    return@withContext "戻した内蔵音声のモデルが完全ではありませんでした"
                }
                val target = File(File(appCtx.filesDir, "tts"), voiceDirName)
                if (target.exists()) target.deleteRecursively()
                target.parentFile?.mkdirs()
                if (!stagedVoice.renameTo(target)) {
                    stagedVoice.copyRecursively(target, overwrite = true)
                }
            }
            GadgetState.log("モデルを控えから戻しました")
            null
        } catch (e: Exception) {
            "モデルを戻せませんでした： ${e.message ?: "不明なエラー"}"
        } finally {
            if (staging.exists()) staging.deleteRecursively()
        }
    }
}
