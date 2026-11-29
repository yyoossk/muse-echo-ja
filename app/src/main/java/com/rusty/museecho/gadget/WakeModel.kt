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

    /** The directory [WakeWord] loads the model from. */
    fun dir(context: Context): File =
        File(context.getExternalFilesDir(null) ?: context.filesDir, WakeWord.MODEL_DIR_NAME)

    /** Same check [WakeWord.modelPresent] does, without needing the service. */
    fun present(context: Context): Boolean {
        val d = dir(context)
        return File(d, "am").isDirectory && File(d, "graph").isDirectory
    }

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    /**
     * Download and install the model. [onProgress] gets 0..100 while the zip
     * downloads (extraction afterwards is quick and unreported). Returns null
     * on success, else a Japanese error message. [control] cancels: the HTTP
     * call is cancelled (the socket closes mid-transfer), the partial zip is
     * deleted, any already-installed model is left untouched, and the result
     * is [DownloadControl.CANCELLED_MESSAGE].
     */
    suspend fun download(context: Context, control: DownloadControl, onProgress: (Int) -> Unit): String? = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val zipFile = File(appCtx.cacheDir, "vosk-model-ja.zip")
        try {
            val req = Request.Builder().url(ZIP_URL)
                .header("User-Agent", "MuseEcho-JA (wake-word model download)")
                .build()
            val call = http.newCall(req)
            control.attach(call)
            try {
                call.execute().use { resp ->
                    if (!resp.isSuccessful) return@withContext "ダウンロードに失敗しました（HTTP ${resp.code}）"
                    val body = resp.body ?: return@withContext "ダウンロードに失敗しました（応答が空でした）"
                    val total = body.contentLength()
                    body.byteStream().use { input ->
                        zipFile.outputStream().use { out ->
                            val buf = ByteArray(64 * 1024)
                            var done = 0L
                            var lastPct = -1
                            while (true) {
                                if (control.isCancelled) throw DownloadCancelledException()
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                done += n
                                if (total > 0) {
                                    val pct = (done * 100 / total).toInt()
                                    if (pct != lastPct) {
                                        lastPct = pct
                                        onProgress(pct)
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

            val modelDir = dir(appCtx)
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
                    return@withContext "モデルの zip に必要なフォルダ（am / graph）がありませんでした"
                }
                if (modelDir.exists()) modelDir.deleteRecursively()
                if (!tmp.renameTo(modelDir)) {
                    tmp.copyRecursively(modelDir, overwrite = true)
                    tmp.deleteRecursively()
                }
            } finally {
                if (tmp.exists()) tmp.deleteRecursively()
            }
            if (!present(appCtx)) return@withContext "モデルを置けませんでした"
            GadgetState.log("ウェイクワードの音声モデルをダウンロードしました")
            null
        } catch (e: DownloadCancelledException) {
            DownloadControl.CANCELLED_MESSAGE
        } catch (e: Exception) {
            // OkHttp reports a cancelled call as an IOException; the flag says which it was.
            if (control.isCancelled) DownloadControl.CANCELLED_MESSAGE
            else "ダウンロードに失敗しました： ${e.message ?: "通信エラー"}"
        } finally {
            zipFile.delete()
        }
    }
}
