package com.rusty.museecho.gadget

import android.content.Context
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Downloads the SenseVoice model that [SenseVoice] transcribes voice
 * notes with, so the user doesn't have to push it with adb. The model
 * (sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17, int8) is hosted
 * on Hugging Face as separate files; the sherpa-onnx release tarball
 * bundles the full-precision model too and runs to ~1 GB, so the two
 * needed files (model.int8.onnx + tokens.txt, ~239 MB in all) come
 * down individually into `<external files>/sense-voice` — the same
 * shape as [WakeModel]'s download. The files are far too big to ship
 * in the APK, and nothing about the wake word depends on them.
 */
object SenseVoiceModel {
    const val MODEL_FILE = "model.int8.onnx"
    const val TOKENS_FILE = "tokens.txt"
    const val DIR_NAME = "sense-voice"

    private const val MODEL_URL =
        "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/model.int8.onnx"
    private const val TOKENS_URL =
        "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/tokens.txt"

    /** Exact sizes of the hosted files; a finished download is verified against them. */
    const val MODEL_BYTES = 239_233_841L
    const val TOKENS_BYTES = 315_894L

    /** SHA-256 of the hosted files, verified after the download. */
    private const val MODEL_SHA256 = "c71f0ce00bec95b07744e116345e33d8cbbe08cef896382cf907bf4b51a2cd51"
    private const val TOKENS_SHA256 = "f449eb28dc567533d7fa59be34e2abca8784f771850c78a47fb731a31429a1dc"

    /** Top-level parts a complete model folder has. */
    val REQUIRED_PARTS = listOf(MODEL_FILE, TOKENS_FILE)

    /** The directory [SenseVoice] loads the model from. */
    fun dir(context: Context): File =
        File(context.getExternalFilesDir(null) ?: context.filesDir, DIR_NAME)

    fun present(context: Context): Boolean = presentIn(dir(context))

    /** The presence check over a directory, kept pure for tests. */
    fun presentIn(dir: File): Boolean =
        File(dir, MODEL_FILE).isFile && File(dir, TOKENS_FILE).isFile

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(300, TimeUnit.SECONDS)
        .build()

    /**
     * Download and install the model. [onProgress] gets 0..100 across
     * the model file (the tokens file is fetched first and is a rounding
     * error by comparison). Returns null on success, else a Japanese
     * error message. [control] cancels: the HTTP call is cancelled and
     * any already-installed model is left untouched; the result is
     * [DownloadControl.CANCELLED_MESSAGE]. An interrupted attempt keeps
     * its partial model file, and the next attempt resumes from it with
     * a Range request instead of starting over.
     */
    suspend fun download(context: Context, control: DownloadControl, onProgress: (Int) -> Unit, onDetail: (String) -> Unit = {}): String? {
        // A corrupt download (wrong bytes) gets one automatic fresh
        // attempt — the staged files are deleted by the first attempt,
        // so the retry really does start over (see VerifyRetry).
        var attempt = 0
        while (true) {
            val problem = downloadOnce(context, control, onProgress, onDetail)
            if (!VerifyRetry.shouldRetry(problem, attempt)) return problem
            GadgetState.log("音声の文字起こしモデルの検証に失敗したため、ダウンロードし直します")
            attempt++
        }
    }

    private suspend fun downloadOnce(context: Context, control: DownloadControl, onProgress: (Int) -> Unit, onDetail: (String) -> Unit = {}): String? = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val modelPart = File(appCtx.cacheDir, "sense-voice-model.int8.onnx")
        val tokensPart = File(appCtx.cacheDir, "sense-voice-tokens.txt")
        var installed = false
        try {
            // An oversize staged file can't be a prefix of the model: drop it.
            if (modelPart.isFile && modelPart.length() > MODEL_BYTES) modelPart.delete()
            val existing = if (modelPart.isFile) modelPart.length() else 0L
            // Stop before the transfer, not in the middle of it: the
            // staged download and the installed copy both need room
            // (see StorageSpace).
            val free = minOf(StorageSpace.freeBytes(modelPart), StorageSpace.freeBytes(dir(appCtx)))
            if (StorageSpace.insufficient(free, StorageSpace.SENSE_VOICE_NEEDED_BYTES, existing)) {
                return@withContext StorageSpace.shortageMessage(StorageSpace.SENSE_VOICE_NEEDED_BYTES, free)
            }

            // Tokens first (small, fetched whole): if this fails, the
            // big transfer never starts.
            if (!tokensPart.isFile || tokensPart.length() != TOKENS_BYTES) {
                val problem = fetchWhole(tokensPart, TOKENS_URL, control)
                if (problem != null) return@withContext problem
            }
            if (control.isCancelled) throw DownloadCancelledException()

            // The model itself, resumable like the wake-word model's zip.
            if (existing < MODEL_BYTES) {
                val req = Request.Builder().url(MODEL_URL)
                    .header("User-Agent", "MuseEcho-JA (SenseVoice model download)")
                    .apply { DownloadResume.rangeHeader(existing)?.let { header("Range", it) } }
                    .build()
                val call = http.newCall(req)
                control.attach(call)
                try {
                    call.execute().use { resp ->
                        when {
                            // The kept file already is the whole model (a
                            // previous attempt downloaded it but didn't
                            // get to install).
                            resp.code == 416 && existing > 0L -> onProgress(100)
                            !resp.isSuccessful -> return@withContext "ダウンロードに失敗しました（HTTP ${resp.code}）"
                            else -> {
                                val body = resp.body ?: return@withContext "ダウンロードに失敗しました（応答が空でした）"
                                val append = existing > 0L && DownloadResume.appends(resp.code)
                                val eta = DownloadEta(MODEL_BYTES)
                                var lastDetail: String? = null
                                body.byteStream().use { input ->
                                    java.io.FileOutputStream(modelPart, append).use { out ->
                                        val buf = ByteArray(64 * 1024)
                                        var done = if (append) existing else 0L
                                        var lastPct = -1
                                        while (true) {
                                            if (control.isCancelled) throw DownloadCancelledException()
                                            val n = input.read(buf)
                                            if (n < 0) break
                                            out.write(buf, 0, n)
                                            done += n
                                            val pct = (done * 100 / MODEL_BYTES).toInt().coerceIn(0, 100)
                                            if (pct != lastPct) {
                                                lastPct = pct
                                                onProgress(pct)
                                            }
                                            eta.sample(done, System.currentTimeMillis())?.let { d ->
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
                } finally {
                    control.detach(call)
                }
            } else {
                onProgress(100)
            }
            if (control.isCancelled) throw DownloadCancelledException()

            // What arrived must be exactly what is hosted; anything else
            // is deleted so the automatic retry (and any later manual
            // one) starts from nothing.
            if (modelPart.length() != MODEL_BYTES || tokensPart.length() != TOKENS_BYTES ||
                sha256Hex(modelPart) != MODEL_SHA256 || sha256Hex(tokensPart) != TOKENS_SHA256
            ) {
                modelPart.delete()
                tokensPart.delete()
                return@withContext "モデルの検証に失敗しました（ダウンロードしたファイルが一致しませんでした）"
            }

            val modelDir = dir(appCtx)
            modelDir.mkdirs()
            moveInto(modelPart, File(modelDir, MODEL_FILE))
            moveInto(tokensPart, File(modelDir, TOKENS_FILE))
            if (!present(appCtx)) {
                return@withContext "モデルの検証に失敗しました（ファイルを置けませんでした）"
            }
            GadgetState.log("音声の文字起こしモデル（SenseVoice）をダウンロードしました")
            installed = true
            null
        } catch (e: DownloadCancelledException) {
            DownloadControl.CANCELLED_MESSAGE
        } catch (e: Exception) {
            // OkHttp reports a cancelled call as an IOException; the flag says which it was.
            if (control.isCancelled) DownloadControl.CANCELLED_MESSAGE
            else "ダウンロードに失敗しました： ${e.message ?: "通信エラー"}"
        } finally {
            // Only a finished install drops the staged files; an
            // interrupted attempt keeps its partial model so the next
            // attempt can resume. (After a successful install the staged
            // paths are already gone — they were moved, not copied.)
            if (installed) {
                modelPart.delete()
                tokensPart.delete()
            }
        }
    }

    /** Fetch [url] into [target] in one go (no resume); null on success, else the error message. */
    private fun fetchWhole(target: File, url: String, control: DownloadControl): String? {
        val req = Request.Builder().url(url)
            .header("User-Agent", "MuseEcho-JA (SenseVoice model download)")
            .build()
        val call = http.newCall(req)
        control.attach(call)
        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) return "ダウンロードに失敗しました（HTTP ${resp.code}）"
                val body = resp.body ?: return "ダウンロードに失敗しました（応答が空でした）"
                body.byteStream().use { input ->
                    target.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            if (control.isCancelled) throw DownloadCancelledException()
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                        }
                    }
                }
            }
        } finally {
            control.detach(call)
        }
        return null
    }

    /** Rename [from] onto [to], falling back to a copy across volumes. */
    private fun moveInto(from: File, to: File) {
        if (from.renameTo(to)) return
        from.copyTo(to, overwrite = true)
        from.delete()
    }

    /** Lowercase hex SHA-256 of [file], streamed so big files never sit in memory. */
    private fun sha256Hex(file: File): String {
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
}
