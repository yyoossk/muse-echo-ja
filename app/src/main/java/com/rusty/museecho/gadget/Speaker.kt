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
 * Speech output with two engines behind one face: the system TTS engine,
 * and the built-in neural voice ([NeuralVoice], MeloTTS via sherpa-onnx)
 * for devices whose system engine has no Japanese voice at all. Which one
 * speaks is decided per utterance by [TtsRouting] from the user's engine
 * choice; with neither usable, [available] is false and callers fall back
 * to captions.
 */
class Speaker(
    context: Context,
    /** The user's chosen voice (a [android.speech.tts.Voice] name), or null for automatic. */
    private val preferredVoiceName: () -> String? = { null },
    /** The user's chosen speech rate (1.0 = the engine's normal speed). */
    private val speechRate: () -> Float = { 1.0f },
    /** The built-in neural voice, if the app wires one. */
    private val neural: NeuralVoice? = null,
    /** The user's engine choice （自動/システム/内蔵）. */
    private val engineChoice: () -> TtsEngineChoice = { TtsEngineChoice.SYSTEM },
) {
    @Volatile
    private var systemAvailable = false

    /** True when the system engine can actually speak Japanese. */
    @Volatile
    var systemJapanese = false
        private set

    /** True when the system engine is up at all (any language). */
    val systemReady: Boolean get() = systemAvailable

    /** Where an utterance would go right now. */
    fun route(): TtsRoute = TtsRouting.route(
        choice = engineChoice(),
        systemReady = systemAvailable,
        systemJapanese = systemJapanese,
        builtinReady = neural?.ready == true,
    )

    val available: Boolean get() = route() != TtsRoute.NONE

    private val neuralWorker = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "neural-voice").apply { isDaemon = true }
    }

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
        // actually has data for wins. Whether ja-JP itself worked is
        // remembered: AUTO routing only trusts the system engine when it
        // can speak Japanese.
        systemJapanese = tts.setLanguage(Locale.JAPAN) >= TextToSpeech.LANG_AVAILABLE
        val ready = systemJapanese || listOf(Locale.getDefault(), Locale.US)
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
        when (route()) {
            TtsRoute.BUILTIN -> {
                neural?.stop()
                speakNeural(text)
            }
            TtsRoute.SYSTEM -> {
                applySpeechRate()
                current = text
                val id = UUID.randomUUID().toString()
                startedAt[id] = System.currentTimeMillis()
                tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
            }
            TtsRoute.NONE -> Unit
        }
    }

    /** The neural path: synthesis runs on its own thread; the blob's
     * speaking state follows the audio, not the request. */
    private fun speakNeural(text: String) {
        val voice = neural ?: return
        current = text
        neuralWorker.execute {
            var spoke = false
            try {
                voice.speakBlocking(text) {
                    spoke = true
                    GadgetState.setSpeaking(true)
                }
            } finally {
                if (spoke) GadgetState.setSpeaking(false)
                if (current === text) current = ""
            }
        }
    }

    /** Speak [text] and wait (up to 2 minutes) until it has been said. */
    suspend fun speakAndWait(text: String): Boolean {
        if (route() == TtsRoute.BUILTIN) {
            val voice = neural ?: return false
            current = text
            val done = CompletableDeferred<Boolean>()
            neuralWorker.execute {
                var spoke = false
                try {
                    voice.speakBlocking(text) {
                        spoke = true
                        GadgetState.setSpeaking(true)
                    }
                } finally {
                    if (spoke) GadgetState.setSpeaking(false)
                    if (current === text) current = ""
                    done.complete(spoke)
                }
            }
            return withTimeoutOrNull(300_000) { done.await() } ?: false
        }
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
        neural?.stop()
        tts.stop()
        GadgetState.setSpeaking(false)
        current = ""
        // tts.stop() doesn't call onDone, so release anyone waiting on speakAndWait.
        pending.values.forEach { it.complete(false) }
        pending.clear()
    }

    fun shutdown() {
        neural?.release()
        tts.shutdown()
    }
}
