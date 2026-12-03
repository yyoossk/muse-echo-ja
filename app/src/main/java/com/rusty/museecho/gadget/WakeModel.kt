package com.rusty.museecho.gadget

import android.content.Context
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Downloads the Vosk Japanese model so the user doesn't have to push it with
 * adb. The zip from alphacephei holds one top folder
 * (vosk-model-small-ja-0.22/) whose contents (am, conf, graph, ivector, …)
 * are exactly what [WakeWord] loads from the model dir, so the download is
 * unpacked with that folder stripped, into the same directory adb pushes
 * used to fill: `<external files>/vosk-model`.
 */
object WakeModel {
    const val ZIP_URL = "https://alphacephei.com/vosk/models/vosk-model-small-ja-0.22.zip"
    private const val TOP_PREFIX = "vosk-model-small-ja-0.22/"

    /** This app's own model folder, the layout from before model sharing. */
    fun privateDir(context: Context): File =
        File(context.getExternalFilesDir(null) ?: context.filesDir, WakeWord.MODEL_DIR_NAME)

    /** Memoised [dir] resolution (round-9 lightweighting, see [DirMemo]). */
    private val dirMemo = DirMemo()

    /**
     * The directory [WakeWord] loads the model from (round-5
     * lightweighting): the shared folder when it holds a complete
     * copy — one download then serves both Muse apps on the device
     * — else this app's private folder (see [SharedModels]).
     * The resolution is memoised (round-9, see [DirMemo]); installs
     * and restores invalidate it via [invalidateDirCache].
     */
    fun dir(context: Context): File = dirMemo.resolve {
        SharedModels.resolveDir(privateDir(context), SharedModels.sharedDir(context, WakeWord.MODEL_DIR_NAME)) { presentIn(it) }
    }

    /** Drop the memoised [dir] resolution (a model install/delete/restore just changed the disk). */
    fun invalidateDirCache() = dirMemo.invalidate()

    /** Where a download installs to: the shared folder when this app may write there, else the private one. */
    fun installDir(context: Context): File =
        SharedModels.installDir(privateDir(context), SharedModels.sharedDir(context, WakeWord.MODEL_DIR_NAME), SharedModels.sharedUsable(context))

    /** Top-level parts a complete model folder has; the startup check (ModelCheck) uses this list. */
    val REQUIRED_PARTS = listOf("am", "graph", "conf", "ivector")

    /**
     * The verification stamp inside the model folder (round-7
     * lightweighting): the same verified-stamp approach
     * [SenseVoiceModel] uses for its model, applied to the wake
     * model. Written once the installed model has been PROVEN —
     * the post-download load test ([WakeWord.testLoad]) passed —
     * its content is the [stampOf] of the files it proved, so
     * replacing, truncating or adding a part invalidates it and
     * the next check runs in full again. While the stamp matches,
     * the startup completeness scan and the load test are skipped:
     * both were already paid for exactly these bytes.
     */
    const val VERIFIED_FILE = "verified.stamp"

    /**
     * A fingerprint of the installed model's parts: each required
     * part's (entry count, last-modified), with -1s for an absent
     * part, in [ModelCheck.fingerprint] shape. The parts are
     * folders, so their size is their entry count rather than a
     * byte length — a file added to or removed from any part
     * changes the stamp.
     */
    fun stampOf(dir: File): String {
        val parts = REQUIRED_PARTS.map { name ->
            val f = File(dir, name)
            Triple(name, if (f.isDirectory) (f.list()?.size ?: 0).toLong() else -1L, if (f.exists()) f.lastModified() else -1L)
        }
        return ModelCheck.fingerprint(parts)
    }

    /** True when [dir]'s stamp file matches its current parts (kept pure for tests). */
    fun verifiedIn(dir: File): Boolean {
        if (!presentIn(dir)) return false
        val stamp = File(dir, VERIFIED_FILE)
        if (!stamp.isFile) return false
        return runCatching { stamp.readText().trim() }.getOrNull() == stampOf(dir)
    }

    /**
     * Note a successful proof of [dir]'s model (the load test
     * passed): write its stamp. Best-effort — a folder this app
     * cannot write (the shared folder in some setups) just means
     * the proof is re-run next time, exactly as before the stamp
     * existed.
     */
    fun markVerified(dir: File) {
        runCatching { File(dir, VERIFIED_FILE).writeText(stampOf(dir)) }
    }

    /** The completeness check over a directory, kept pure for tests. */
    fun presentIn(d: File): Boolean =
        File(d, "am").isDirectory && File(d, "graph").isDirectory

    /** Same check [WakeWord.modelPresent] does, without needing the service. */
    fun present(context: Context): Boolean = presentIn(dir(context))

    /** The corrupt-zip verdict [download] returns (and [VerifyRetry] retries once on). */
    const val CORRUPT_ZIP_MESSAGE = "モデルの zip が不正でした"

    /**
     * The verdict for an exception thrown while the downloaded zip
     * was being extracted, or null when the exception isn't the
     * zip's fault (a cancel, a disk error) and must propagate as
     * before. A [java.util.zip.ZipException] (bad CRC, bad header)
     * or an [java.io.EOFException] (a truncated entry) means the
     * kept file's bytes are wrong — the same verdict the structural
     * checks in [download] return. Pure, for tests.
     */
    fun extractionFailureMessage(e: Throwable): String? =
        if (e is java.util.zip.ZipException || e is java.io.EOFException) CORRUPT_ZIP_MESSAGE else null

    private val http = SharedHttp.client(connectSeconds = 20, readSeconds = 120)

    /**
     * Download and install the model. [onProgress] gets 0..100 while the zip
     * downloads (extraction afterwards is quick and unreported). Returns null
     * on success, else a Japanese error message. [control] cancels: the HTTP
     * call is cancelled (the socket closes mid-transfer) and any
     * already-installed model is left untouched; the result is
     * [DownloadControl.CANCELLED_MESSAGE]. An interrupted attempt (cancel,
     * network failure) keeps its partial zip, and the next attempt resumes
     * from it with a Range request instead of starting over.
     */
    suspend fun download(context: Context, control: DownloadControl, onProgress: (Int) -> Unit, onDetail: (String) -> Unit = {}): String? {
        // A corrupt download (bad zip, missing model folders) gets one
        // automatic fresh attempt — the bad zip is deleted by the first
        // attempt, so the retry really does start over (see VerifyRetry).
        var attempt = 0
        while (true) {
            val problem = downloadOnce(context, control, onProgress, onDetail)
            if (!VerifyRetry.shouldRetry(problem, attempt)) return problem
            GadgetState.log("ウェイクワードのモデルの検証に失敗したため、ダウンロードし直します")
            attempt++
        }
    }

    private suspend fun downloadOnce(context: Context, control: DownloadControl, onProgress: (Int) -> Unit, onDetail: (String) -> Unit = {}): String? = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val zipFile = File(appCtx.cacheDir, "vosk-model-ja.zip")
        var installed = false
        try {
            val existing = if (zipFile.isFile) zipFile.length() else 0L
            // Stop before the transfer, not in the middle of it: the zip
            // and the unpacked model both need room (see StorageSpace).
            val free = minOf(StorageSpace.freeBytes(zipFile), StorageSpace.freeBytes(installDir(appCtx)))
            if (StorageSpace.insufficient(free, StorageSpace.WAKE_MODEL_NEEDED_BYTES, existing)) {
                return@withContext StorageSpace.shortageMessage(StorageSpace.WAKE_MODEL_NEEDED_BYTES, free)
            }
            val req = Request.Builder().url(ZIP_URL)
                .header("User-Agent", "MuseEcho-JA (wake-word model download)")
                .apply { DownloadResume.rangeHeader(existing)?.let { header("Range", it) } }
                .build()
            val call = http.newCall(req)
            control.attach(call)
            try {
                call.execute().use { resp ->
                    when {
                        // The kept file already is the whole zip (a previous
                        // attempt downloaded it but didn't get to install).
                        resp.code == 416 && existing > 0L -> onProgress(100)
                        !resp.isSuccessful -> return@withContext "ダウンロードに失敗しました（HTTP ${resp.code}）"
                        else -> {
                            val body = resp.body ?: return@withContext "ダウンロードに失敗しました（応答が空でした）"
                            val append = existing > 0L && DownloadResume.appends(resp.code)
                            val total = DownloadResume.totalBytes(body.contentLength(), existing, append)
                            val eta = if (total > 0) DownloadEta(total) else null
                            var lastDetail: String? = null
                            body.byteStream().use { input ->
                                java.io.FileOutputStream(zipFile, append).use { out ->
                                    val buf = ByteArray(64 * 1024)
                                    var done = if (append) existing else 0L
                                    var lastPct = -1
                                    while (true) {
                                        if (control.isCancelled) throw DownloadCancelledException()
                                        val n = input.read(buf)
                                        if (n < 0) break
                                        out.write(buf, 0, n)
                                        done += n
                                        if (total > 0) {
                                            val pct = (done * 100 / total).toInt().coerceIn(0, 100)
                                            if (pct != lastPct) {
                                                lastPct = pct
                                                onProgress(pct)
                                            }
                                            eta?.sample(done, System.currentTimeMillis())?.let { d ->
                                                if (d != lastDetail) {
                                                    lastDetail = d
                                                    onDetail(d)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } finally {
                control.detach(call)
            }
            if (control.isCancelled) throw DownloadCancelledException()
            if (zipFile.length() == 0L) return@withContext "ダウンロードに失敗しました（ファイルが空でした）"

            val modelDir = installDir(appCtx)
            val parent = modelDir.parentFile ?: return@withContext "モデルの置き場所が分かりませんでした"
            parent.mkdirs()
            val tmp = File(parent, "${WakeWord.MODEL_DIR_NAME}.tmp-${System.currentTimeMillis()}")
            try {
                ZipInputStream(zipFile.inputStream().buffered()).use { zip ->
                    while (true) {
                        if (control.isCancelled) throw DownloadCancelledException()
                        val entry = zip.nextEntry ?: break
                        val name = entry.name
                        if (!name.startsWith(TOP_PREFIX)) continue
                        val rel = name.removePrefix(TOP_PREFIX)
                        if (rel.isBlank()) continue
                        val out = File(tmp, rel)
                        // No escaping the staging dir, whatever the zip claims.
                        if (!out.canonicalPath.startsWith(tmp.canonicalPath + File.separator)) {
                            zipFile.delete() // corrupt: don't keep it for a resume
                            return@withContext "モデルの zip が不正でした"
                        }
                        if (entry.isDirectory) {
                            out.mkdirs()
                        } else {
                            out.parentFile?.mkdirs()
                            out.outputStream().use { zip.copyTo(it) }
                        }
                        zip.closeEntry()
                    }
                }
                if (!File(tmp, "am").isDirectory || !File(tmp, "graph").isDirectory) {
                    zipFile.delete() // not a usable model zip: don't keep it for a resume
                    return@withContext "モデルの zip に必要なフォルダ（am / graph）がありませんでした"
                }
                if (modelDir.exists()) modelDir.deleteRecursively()
                if (!tmp.renameTo(modelDir)) {
                    tmp.copyRecursively(modelDir, overwrite = true)
                    tmp.deleteRecursively()
                }
            } catch (e: Exception) {
                // A zip that fails WHILE being read (bad CRC, a
                // truncated entry) is the same verdict as the two
                // structural ones above: the kept file's bytes are
                // wrong. Without this, the exception fell into the
                // generic download-failure catch, the corrupt zip
                // was KEPT, and — once its length reached the hosted
                // zip's — every later attempt took the HTTP 416
                // "already complete" path and failed extraction
                // identically, forever. Drop it and let VerifyRetry
                // make the one fresh attempt, exactly like the
                // structural verdicts. Anything else (a cancel, a
                // disk error) is rethrown untouched.
                val verdict = extractionFailureMessage(e)
                if (verdict == null) throw e
                zipFile.delete() // corrupt: don't keep it for a resume
                return@withContext verdict
            } finally {
                if (tmp.exists()) tmp.deleteRecursively()
            }
            if (!present(appCtx)) return@withContext "モデルを置けませんでした"
            GadgetState.log("ウェイクワードの音声モデルをダウンロードしました")
            installed = true
            invalidateDirCache()
            null
        } catch (e: DownloadCancelledException) {
            DownloadControl.CANCELLED_MESSAGE
        } catch (e: Exception) {
            // OkHttp reports a cancelled call as an IOException; the flag says which it was.
            if (control.isCancelled) DownloadControl.CANCELLED_MESSAGE
            else "ダウンロードに失敗しました： ${e.message ?: "通信エラー"}"
        } finally {
            // Only a finished install drops the zip; an interrupted attempt
            // keeps its partial file so the next attempt can resume.
            if (installed) zipFile.delete()
        }
    }
}
