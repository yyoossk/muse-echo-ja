package com.rusty.museecho.gadget

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * On-device text-to-speech via the system TTS engine. The JA edition dropped
 * the bundled sherpa-onnx/Piper neural voice (it was English-only and most of
 * the APK); the system engine speaks Japanese first. Without an engine,
 * [available] is false and callers fall back to captions.
 */
class Speaker(context: Context) {
    @Volatile
    private var systemAvailable = false

    val available: Boolean get() = systemAvailable

    private val pending = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    private val appContext = context.applicationContext
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    // The init callback can fire inside the constructor (on failure), before
    // `tts` is assigned, so it's always handled on the next main-loop turn.
    private var engine: String? = null
    private var tts: TextToSpeech = TextToSpeech(appContext, { status -> main.post { onInit(status, retried = false) } }, engine)

    private val startedAt = ConcurrentHashMap<String, Long>()

    private fun onInit(status: Int, retried: Boolean) {
        if (status != TextToSpeech.SUCCESS && !retried) {
            // The system default can name an engine that's no longer installed;
            // fall back to whichever engine is.
            val engine = tts.engines.firstOrNull()?.name
            if (engine != null) {
                tts.shutdown()
                this.engine = engine
                tts = TextToSpeech(appContext, { status -> main.post { onInit(status, retried = true) } }, engine)
                return
            }
        }
        systemAvailable = status == TextToSpeech.SUCCESS && configure()
        GadgetState.log(if (systemAvailable) "システムの読み上げの準備ができました（${engine ?: tts.defaultEngine}）" else "システムの読み上げエンジンがありません")
    }

    private fun configure(): Boolean {
        // JA fork: the system voice speaks Japanese first. Try ja-JP, then the
        // device default locale, then US English; the first one the engine
        // actually has data for wins.
        val ready = listOf(Locale.JAPAN, Locale.getDefault(), Locale.US)
            .any { tts.setLanguage(it) >= TextToSpeech.LANG_AVAILABLE }
        if (!ready) return false
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String) {
                GadgetState.setSpeaking(true)
                startedAt.remove(utteranceId)?.let { GadgetState.log("発話開始まで ${System.currentTimeMillis() - it} ミリ秒") }
            }
            override fun onDone(utteranceId: String) {
                GadgetState.setSpeaking(false)
                current = ""
                pending.remove(utteranceId)?.complete(true)
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String) {
                GadgetState.setSpeaking(false)
                current = ""
                pending.remove(utteranceId)?.complete(false)
            }
        })
        return true
    }

    /** The text being spoken now, so a spoken "stop" in it isn't mistaken for you. */
    @Volatile
    var current = ""
        private set

    fun speak(text: String) {
        if (!systemAvailable) return
        current = text
        val id = UUID.randomUUID().toString()
        startedAt[id] = System.currentTimeMillis()
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
    }

    /** Speak [text] and wait (up to 2 minutes) until it has been said. */
    suspend fun speakAndWait(text: String): Boolean {
        if (!systemAvailable) return false
        val id = UUID.randomUUID().toString()
        current = text
        val done = CompletableDeferred<Boolean>()
        pending[id] = done
        startedAt[id] = System.currentTimeMillis()
        if (tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) != TextToSpeech.SUCCESS) {
            pending.remove(id)
            return false
        }
        return withTimeoutOrNull(120_000) { done.await() } ?: false
    }

    fun stop() {
        tts.stop()
        GadgetState.setSpeaking(false)
        current = ""
        // tts.stop() doesn't call onDone, so release anyone waiting on speakAndWait.
        pending.values.forEach { it.complete(false) }
        pending.clear()
    }

    fun shutdown() {
        tts.shutdown()
    }
}
