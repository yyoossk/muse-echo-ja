package com.rusty.museecho.gadget

import android.content.Context
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * A downloadable built-in TTS voice. Stored by [Enum.name] in Prefs.
 *
 * Only MeloTTS ships: the one official Piper Japanese voice
 * (ja_JP-hi_fi_captain) is trained on OpenJTalk phonemization, which
 * sherpa-onnx cannot reproduce (its Piper frontend uses espeak-ng, whose
 * Japanese voice has no kanji coverage — the output is gibberish; verified
 * 2026-11-29, see docs/JA_TTS.md). A voice must never appear here until a
 * pack has been synthesis-tested end to end.
 */
enum class BuiltinVoice(
    val label: String,
    val dirName: String,
    /** The verified pack zip, hosted split into parts (a single 158 MB asset
     * is too large for the release tooling); reassembled in order. */
    val partUrls: List<String>,
    /** SHA-256 of the reassembled zip; the download is rejected on mismatch. */
    val zipSha256: String,
    /** Total size of the reassembled zip, for overall progress. */
    val zipBytes: Long,
    val sizeHint: String,
) {
    MELO(
        "MeloTTS",
        "melo-ja-v2",
        (1..4).map {
            "https://github.com/yyoossk/muse-echo-ja/releases/download/" +
                "tts-melo-ja-v2/tts-model-melo-ja-v2.zip.part$it"
        },
        "d72579682214b880d8fe5602ba2ca42c423fc7371a047342ca29db76b7857f13",
        158_427_654L,
        "約158MB",
    );

    companion object {
        fun fromName(name: String?): BuiltinVoice =
            entries.firstOrNull { it.name == name } ?: MELO
    }
}

/**
 * Downloads a built-in voice pack (a zip with model.onnx / lexicon.txt /
 * tokens.txt at the top level) into the app's files dir, the same shape as
 * [WakeModel]: the user taps one button instead of pushing files with adb.
 */
object TtsModel {
    /** Files a complete pack must have; the startup check (ModelCheck) uses the same list. */
    val REQUIRED = listOf("model.onnx", "lexicon.txt", "tokens.txt")

    /** The hosted parts were split at 45 MiB; every part but the last is this size. */
    private const val PART_BYTES = 47_185_920L

    /** The directory [NeuralVoice] loads this voice from. */
    fun dir(context: Context, voice: BuiltinVoice): File =
        File(File(context.filesDir, "tts"), voice.dirName)

    fun present(context: Context, voice: BuiltinVoice): Boolean {
        val d = dir(context, voice)
        return REQUIRED.all { File(d, it).isFile }
    }

    /** Pack directories superseded by the current pack, per voice. The v1
     * MeloTTS pack (dirName "melo-ja") read Japanese incorrectly — its
     * lexicon's tone ids were invalid for the model — and v2 replaced it
     * under a new dirName so existing installs fetch the new pack instead
     * of seeing the old one as present (see BUILD_REPORT §36). */
    private val SUPERSEDED_DIR_NAMES: Map<BuiltinVoice, List<String>> =
        mapOf(BuiltinVoice.MELO to listOf("melo-ja"))

    /** Directories under the tts folder [parent] that a successful install
     * of [voice]'s current pack makes stale. Pure, for tests. */
    internal fun supersededDirs(parent: File, voice: BuiltinVoice): List<File> =
        SUPERSEDED_DIR_NAMES[voice].orEmpty()
            .filter { it != voice.dirName }
            .map { File(parent, it) }

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(300, TimeUnit.SECONDS)
        .build()

    /** Lowercase hex SHA-256 of [file], streamed so the 158 MB pack never
     * sits in memory. */
    internal fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Download and install the voice pack: fetch the hosted parts in order,
     * reassemble them into one zip, verify its SHA-256, then extract.
     * [onProgress] gets 0..100 across all parts combined (extraction
     * afterwards is quick and unreported). Returns null on success, else a
     * Japanese error message. [control] cancels: the in-flight part's HTTP
     * call is cancelled (the socket closes mid-transfer), any
     * already-installed pack is left untouched, and the result is
     * [DownloadControl.CANCELLED_MESSAGE]. An interrupted attempt keeps its
     * part files, and the next attempt resumes: finished parts are skipped
     * and a part-way part continues with a Range request.
     */
    suspend fun download(context: Context, voice: BuiltinVoice, control: DownloadControl, onProgress: (Int) -> Unit, onDetail: (String) -> Unit = {}): String? {
        // A pack that fails verification gets one automatic fresh
        // attempt — the failed attempt drops its parts, so the retry
        // really does start over (see VerifyRetry).
        var attempt = 0
        while (true) {
            val problem = downloadOnce(context, voice, control, onProgress, onDetail)
            if (!VerifyRetry.shouldRetry(problem, attempt)) return problem
            GadgetState.log("内蔵音声のモデルの検証に失敗したため、ダウンロードし直します")
            attempt++
        }
    }

    private suspend fun downloadOnce(context: Context, voice: BuiltinVoice, control: DownloadControl, onProgress: (Int) -> Unit, onDetail: (String) -> Unit = {}): String? =
        withContext(Dispatchers.IO) {
            val appCtx = context.applicationContext
            val zipFile = File(appCtx.cacheDir, "tts-model-${voice.dirName}.zip")
            fun partFile(index: Int) = File(appCtx.cacheDir, "tts-model-${voice.dirName}.part${index + 1}")
            fun deleteParts() = voice.partUrls.indices.forEach { partFile(it).delete() }
            // Verification failure also drops the parts: a corrupt part must
            // not poison the next attempt's resume.
            var keepParts = true
            try {
                // Stop before the transfer, not in the middle of it: the
                // parts, the reassembled zip and the extracted model all
                // need room at once (see StorageSpace). Parts an earlier
                // attempt already fetched count towards the total.
                val haveParts = voice.partUrls.indices.sumOf { i ->
                    partFile(i).let { if (it.isFile) it.length() else 0L }
                }
                val free = minOf(StorageSpace.freeBytes(zipFile), StorageSpace.freeBytes(dir(appCtx, voice)))
                val needed = StorageSpace.ttsModelNeededBytes(voice)
                if (StorageSpace.insufficient(free, needed, haveParts)) {
                    return@withContext StorageSpace.shortageMessage(needed, free)
                }
                val buf = ByteArray(64 * 1024)
                var baseDone = 0L
                var lastPct = -1
                val eta = DownloadEta(voice.zipBytes)
                var lastDetail: String? = null
                fun report(current: Long) {
                    val pct = (current * 100 / voice.zipBytes).toInt().coerceIn(0, 100)
                    if (pct != lastPct) {
                        lastPct = pct
                        onProgress(pct)
                    }
                    eta.sample(current, System.currentTimeMillis())?.let { d ->
                        if (d != lastDetail) {
                            lastDetail = d
                            onDetail(d)
                        }
                    }
                }
                for ((index, partUrl) in voice.partUrls.withIndex()) {
                    if (control.isCancelled) throw DownloadCancelledException()
                    val expected = DownloadResume.partSize(voice.zipBytes, voice.partUrls.size, PART_BYTES, index)
                    val file = partFile(index)
                    val have = if (file.isFile) file.length() else 0L
                    if (have == expected) {
                        // Already fetched by an earlier attempt.
                        baseDone += expected
                        report(baseDone)
                        continue
                    }
                    val startFrom = if (DownloadResume.resumable(have, expected)) have else 0L
                    val req = Request.Builder().url(partUrl)
                        .header("User-Agent", "MuseEcho-JA (built-in TTS model download)")
                        .apply { DownloadResume.rangeHeader(startFrom)?.let { header("Range", it) } }
                        .build()
                    val call = http.newCall(req)
                    control.attach(call)
                    try {
                        call.execute().use { resp ->
                            if (resp.code == 416 && startFrom > 0L) {
                                // Past the end of the part: the kept bytes
                                // aren't the whole part, so they can't be
                                // trusted — drop them; a retry fetches this
                                // part fresh.
                                file.delete()
                                return@withContext "ダウンロードに失敗しました（${index + 1} / ${voice.partUrls.size} 個目、HTTP 416）"
                            }
                            if (!resp.isSuccessful) {
                                return@withContext "ダウンロードに失敗しました（${index + 1} / ${voice.partUrls.size} 個目、HTTP ${resp.code}）"
                            }
                            val body = resp.body
                                ?: return@withContext "ダウンロードに失敗しました（応答が空でした）"
                            val append = startFrom > 0L && DownloadResume.appends(resp.code)
                            var partDone = if (append) startFrom else 0L
                            body.byteStream().use { input ->
                                java.io.FileOutputStream(file, append).use { out ->
                                    while (true) {
                                        if (control.isCancelled) throw DownloadCancelledException()
                                        val n = input.read(buf)
                                        if (n < 0) break
                                        out.write(buf, 0, n)
                                        partDone += n
                                        report(baseDone + partDone)
                                    }
                                }
                            }
                        }
                    } finally {
                        control.detach(call)
                    }
                    baseDone += if (file.isFile) file.length() else 0L
                }
                if (control.isCancelled) throw DownloadCancelledException()

                // Reassemble the parts in order and verify the whole pack.
                zipFile.outputStream().use { out ->
                    for ((index, _) in voice.partUrls.withIndex()) {
                        partFile(index).inputStream().buffered().use { it.copyTo(out) }
                    }
                }
                if (zipFile.length() != voice.zipBytes) {
                    keepParts = false
                    return@withContext "ダウンロードしたファイルの検証に失敗しました（大きさが一致しませんでした）"
                }
                if (sha256Hex(zipFile) != voice.zipSha256) {
                    keepParts = false
                    return@withContext "ダウンロードしたファイルの検証に失敗しました（内容が一致しませんでした）"
                }

                val modelDir = dir(appCtx, voice)
                val parent = modelDir.parentFile ?: return@withContext "モデルの置き場所が分かりませんでした"
                parent.mkdirs()
                val tmp = File(parent, "${voice.dirName}.tmp-${System.currentTimeMillis()}")
                try {
                    ZipInputStream(zipFile.inputStream().buffered()).use { zip ->
                        while (true) {
                            if (control.isCancelled) throw DownloadCancelledException()
                            val entry = zip.nextEntry ?: break
                            val rel = entry.name
                            if (rel.isBlank() || rel.endsWith("/")) {
                                zip.closeEntry()
                                continue
                            }
                            val out = File(tmp, rel)
                            // No escaping the staging dir, whatever the zip claims.
                            if (!out.canonicalPath.startsWith(tmp.canonicalPath + File.separator)) {
                                return@withContext "モデルの zip が不正でした"
                            }
                            out.parentFile?.mkdirs()
                            out.outputStream().use { zip.copyTo(it) }
                            zip.closeEntry()
                        }
                    }
                    val missing = REQUIRED.filter { !File(tmp, it).isFile }
                    if (missing.isNotEmpty()) {
                        return@withContext "モデルの zip に必要なファイル（${missing.joinToString("、")}）がありませんでした"
                    }
                    if (modelDir.exists()) modelDir.deleteRecursively()
                    if (!tmp.renameTo(modelDir)) {
                        tmp.copyRecursively(modelDir, overwrite = true)
                        tmp.deleteRecursively()
                    }
                } finally {
                    if (tmp.exists()) tmp.deleteRecursively()
                }
                if (!present(appCtx, voice)) return@withContext "モデルを置けませんでした"
                GadgetState.log("内蔵の読み上げモデル（${voice.label}）をダウンロードしました")
                // The new pack is in: drop any superseded pack directory
                // (the v1 pack lived under another name) so a storage-tight
                // device never holds two ~170 MB packs at once.
                supersededDirs(parent, voice).forEach { stale ->
                    if (stale.exists() && stale.deleteRecursively()) {
                        GadgetState.log("古い内蔵音声モデル（${stale.name}）を削除しました")
                    }
                }
                deleteParts()
                null
            } catch (e: DownloadCancelledException) {
                DownloadControl.CANCELLED_MESSAGE
            } catch (e: Exception) {
                // OkHttp reports a cancelled call as an IOException; the flag says which it was.
                if (control.isCancelled) DownloadControl.CANCELLED_MESSAGE
                else "ダウンロードに失敗しました： ${e.message ?: "通信エラー"}"
            } finally {
                zipFile.delete()
                if (!keepParts) deleteParts()
            }
        }
}
