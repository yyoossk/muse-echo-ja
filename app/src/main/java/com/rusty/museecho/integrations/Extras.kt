package com.rusty.museecho.integrations

import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import okhttp3.OkHttpClient
import okhttp3.Request

/** One tap-to-send button on the home screen: a label and the request it sends. */
@Serializable
data class QuickAction(val label: String, val prompt: String)

class QuickActions(file: File) : JsonFileState<List<QuickAction>>(file, ListSerializer(QuickAction.serializer()), DEFAULTS) {
    fun set(actions: List<QuickAction>) = update {
        actions.map { QuickAction(it.label.trim().take(18), it.prompt.trim().take(500)) }
            .filter { it.label.isNotEmpty() && it.prompt.isNotEmpty() }.take(MAX)
    }

    companion object {
        const val MAX = 4
        val DEFAULTS = listOf(
            QuickAction("おやすみ", "おやすみのルーティン: TV がついていれば消して、明日の最初のアラームか予定を教えて、" +
                "短い一文でおやすみと言ってください。"),
            QuickAction("映画の時間", "映画の時間: Echo Show の明るさを 10 にして、Roku TV をホーム画面に切り替えて、" +
                "短く確認してください。"),
            QuickAction("何かある？", "今知っておくべきことはありますか？天気、次の予定、Latitude サーバーの問題を短く教えてください。"),
            QuickAction("出かける", "出かけます。出かける前に持つものや知っておくことはありますか？短く教えてください。"),
        )
    }
}

/**
 * Optional quick-action sets for parts of the day; an empty set falls back to the
 * all-day buttons. Morning is 5 a.m. to noon, afternoon noon to 5 p.m., evening the rest.
 */
@Serializable
data class QuickActionSets(
    val morning: List<QuickAction> = emptyList(),
    val afternoon: List<QuickAction> = emptyList(),
    val evening: List<QuickAction> = emptyList(),
) {
    fun forHour(hour: Int): List<QuickAction> = when (hour) {
        in 5..11 -> morning
        in 12..16 -> afternoon
        else -> evening
    }

    companion object {
        fun periodOf(hour: Int) = when (hour) { in 5..11 -> "morning"; in 12..16 -> "afternoon"; else -> "evening" }
    }
}

class QuickActionTimes(file: File) : JsonFileState<QuickActionSets>(file, QuickActionSets.serializer(), QuickActionSets()) {
    private fun clean(list: List<QuickAction>) = list.map { QuickAction(it.label.trim().take(18), it.prompt.trim().take(500)) }
        .filter { it.label.isNotEmpty() && it.prompt.isNotEmpty() }.take(QuickActions.MAX)

    fun set(period: String, list: List<QuickAction>) = update { s ->
        when (period) {
            "morning" -> s.copy(morning = clean(list))
            "afternoon" -> s.copy(afternoon = clean(list))
            "evening" -> s.copy(evening = clean(list))
            else -> s
        }
    }
}

/**
 * Photos for the idle slideshow: files pushed to the app's `frame/` folder
 * (adb or the laptop) plus pictures Muse adds by URL, cached locally.
 */
class PhotoFrame(
    val dir: File,
    private val http: OkHttpClient = com.rusty.museecho.gadget.SharedHttp.client(callSeconds = 60),
    /** The app cache, when the caller has one: imported photos get their display-sized copy at import time (see [add]). */
    private val cacheDir: File? = null,
) {
    init {
        dir.mkdirs()
    }

    fun photos(): List<File> = dir.listFiles()
        ?.filter { it.isFile && it.extension.lowercase() in setOf("jpg", "jpeg", "png", "webp") && it.length() > 0 }
        ?.sortedBy { it.name }.orEmpty()

    /** Download [url] into the frame. Returns the saved file's name. */
    suspend fun add(url: String): String = withContext(Dispatchers.IO) {
        require(url.startsWith("http://") || url.startsWith("https://")) { "url must be http:// or https://" }
        require(photos().size < MAX_PHOTOS) { "the frame is full ($MAX_PHOTOS photos); remove some first" }
        http.newCall(Request.Builder().url(url).build()).execute().use { resp ->
            if (!resp.isSuccessful) error("download failed (HTTP ${resp.code})")
            val bytes = resp.body?.bytes() ?: error("empty download")
            require(bytes.size <= 12 * 1024 * 1024) { "image too large" }
            val ext = when {
                bytes.size > 3 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() -> "png"
                bytes.size > 12 && String(bytes, 8, 4) == "WEBP" -> "webp"
                bytes.size > 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() -> "jpg"
                else -> error("not a JPEG, PNG or WebP image")
            }
            val name = "url-" + MessageDigest.getInstance("SHA-1").digest(url.toByteArray())
                .joinToString("") { "%02x".format(it) }.take(12) + "." + ext
            val saved = File(dir, name)
            saved.writeBytes(bytes)
            // The display-sized copy is made NOW, at import time
            // (round-7 lightweighting, see SlideCopies): the
            // slideshow's first display of an imported photo used
            // to pay the full-resolution decode and only then write
            // its copy. Import already holds the bytes, so the copy
            // is decoded from them here — sampled to the display's
            // size with Downscale — and the first display reads the
            // copy like every later one. Best-effort: a photo that
            // won't decode still imports, and its copy is made on
            // first display exactly as before.
            val cache = cacheDir
            if (cache != null) {
                runCatching {
                    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                        val sample = com.rusty.museecho.gadget.Downscale.sampleSize(
                            bounds.outWidth, bounds.outHeight, DISPLAY_W, DISPLAY_H)
                        val bmp = android.graphics.BitmapFactory.decodeByteArray(
                            bytes, 0, bytes.size,
                            android.graphics.BitmapFactory.Options().apply {
                                inSampleSize = sample
                                // Opaque sources decode as RGB_565 (round-8, see OpaqueDecodePolicy).
                                if (com.rusty.museecho.gadget.OpaqueDecodePolicy.allowsRgb565(bounds.outMimeType)) {
                                    inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
                                }
                            })
                        if (bmp != null) {
                            com.rusty.museecho.gadget.SlideCopies.writeCopy(cache, saved, bmp)
                            bmp.recycle()
                        }
                    }
                }
            }
            name
        }
    }

    /** Remove one photo by file name, or all with "all". Returns how many went. */
    fun remove(which: String): Int {
        val targets = if (which.equals("all", true)) photos() else photos().filter { it.name == which }
        targets.forEach { it.delete() }
        return targets.size
    }

    companion object {
        const val MAX_PHOTOS = 200

        /** The display box imported photos are copied at (the Echo's 960×480 screen; see SlideCopies). */
        const val DISPLAY_W = 960
        const val DISPLAY_H = 480
    }
}
