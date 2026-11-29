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
    val zipUrl: String,
    val sizeHint: String,
) {
    MELO(
        "MeloTTS",
        "melo-ja",
        "https://github.com/yyoossk/muse-echo-ja/releases/download/tts-melo-ja-v1/tts-model-melo-ja.zip",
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
    private val REQUIRED = listOf("model.onnx", "lexicon.txt", "tokens.txt")

    /** The directory [NeuralVoice] loads this voice from. */
    fun dir(context: Context, voice: BuiltinVoice): File =
        File(File(context.filesDir, "tts"), voice.dirName)

    fun present(context: Context, voice: BuiltinVoice): Boolean {
        val d = dir(context, voice)
        return REQUIRED.all { File(d, it).isFile }
    }

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(300, TimeUnit.SECONDS)
        .build()

    /**
     * Download and install the voice pack. [onProgress] gets 0..100 while
     * the zip downloads (extraction afterwards is quick and unreported).
     * Returns null on success, else a Japanese error message.
     */
    suspend fun download(context: Context, voice: BuiltinVoice, onProgress: (Int) -> Unit): String? =
        withContext(Dispatchers.IO) {
            val appCtx = context.applicationContext
            val zipFile = File(appCtx.cacheDir, "tts-model-${voice.dirName}.zip")
            try {
                val req = Request.Builder().url(voice.zipUrl)
                    .header("User-Agent", "MuseEcho-JA (built-in TTS model download)")
                    .build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@withContext "ダウンロードに失敗しました（HTTP ${resp.code}）"
                    val body = resp.body ?: return@withContext "ダウンロードに失敗しました（応答が空でした）"
                    val total = body.contentLength()
                    body.byteStream().use { input ->
                        zipFile.outputStream().use { out ->
                            val buf = ByteArray(64 * 1024)
                            var done = 0L
                            var lastPct = -1
                            while (true) {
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
                if (zipFile.length() == 0L) return@withContext "ダウンロードに失敗しました（ファイルが空でした）"

                val modelDir = dir(appCtx, voice)
                val parent = modelDir.parentFile ?: return@withContext "モデルの置き場所が分かりませんでした"
                parent.mkdirs()
                val tmp = File(parent, "${voice.dirName}.tmp-${System.currentTimeMillis()}")
                try {
                    ZipInputStream(zipFile.inputStream().buffered()).use { zip ->
                        while (true) {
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
                null
            } catch (e: Exception) {
                "ダウンロードに失敗しました： ${e.message ?: "通信エラー"}"
            } finally {
                zipFile.delete()
            }
        }
}
