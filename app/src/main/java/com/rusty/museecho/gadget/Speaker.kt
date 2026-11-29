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
class Speaker(
    context: Context,
    /** The user's chosen voice (a [android.speech.tts.Voice] name), or null for automatic. */
    private val preferredVoiceName: () -> String? = { null },
    /** The user's chosen speech rate (1.0 = the engine's normal speed). */
    private val speechRate: () -> Float = { 1.0f },
) {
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
        applyPreferredVoice()
        applySpeechRate()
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

    /**
     * Apply the user's chosen voice, if the engine has it. A voice that isn't
     * there (engine changed, voice uninstalled) leaves the automatic
     * language choice from [configure] in place.
     */
    fun applyPreferredVoice() {
        if (!systemAvailable) return
        val name = preferredVoiceName()?.takeIf { it.isNotBlank() } ?: return
        val voice = runCatching { tts.voices }.getOrNull()?.firstOrNull { it.name == name } ?: return
        runCatching { tts.setVoice(voice) }
    }

    /**
     * The engine's voices for the Setup picker: (Voice.name, label) pairs,
     * Japanese voices first, then the device locale's. Empty until the
     * engine is ready.
     */
    fun voiceChoices(): List<Pair<String, String>> {
        if (!systemAvailable) return emptyList()
        val all = runCatching { tts.voices }.getOrNull().orEmpty()
        val ja = all.filter { it.locale.language == "ja" }
        val local = all.filter { it.locale.language != "ja" && it.locale.language == Locale.getDefault().language }
        return (ja.sortedBy { it.name } + local.sortedBy { it.name }).distinctBy { it.name }
            .take(40)
            .map { it.name to "${it.name}（${it.locale.getDisplayName(Locale.JAPANESE)}）" }
    }

    /** The text being spoken now, so a spoken "stop" in it isn't mistaken for you. */
    @Volatile
    var current = ""
        private set

    /**
     * Apply the user's chosen speech rate; a bad value leaves the engine's
     * rate alone. No availability guard: [configure] calls this before
     * [systemAvailable] flips, and the engine object is safe to call by then.
     */
    fun applySpeechRate() {
        runCatching { tts.setSpeechRate(speechRate().coerceIn(0.25f, 4.0f)) }
    }

    fun speak(text: String) {
        if (!systemAvailable) return
        applySpeechRate()
        current = text
        val id = UUID.randomUUID().toString()
        startedAt[id] = System.currentTimeMillis()
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
    }

    /** Speak [text] and wait (up to 2 minutes) until it has been said. */
    suspend fun speakAndWait(text: String): Boolean {
        if (!systemAvailable) return false
        applySpeechRate()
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
