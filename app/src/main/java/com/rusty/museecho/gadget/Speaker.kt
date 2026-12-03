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
 * Speech output on the system TTS engine. Which utterances speak at all
 * is decided by [TtsRouting] from the user's engine choice; when the
 * engine can't speak Japanese (or isn't up), [available] is false and
 * callers fall back to captions. (The built-in neural voice was removed:
 * its Japanese output was incorrect on real hardware.)
 */
class Speaker(
    context: Context,
    /** The user's chosen voice (a [android.speech.tts.Voice] name), or null for automatic. */
    private val preferredVoiceName: () -> String? = { null },
    /** The user's chosen speech rate (1.0 = the engine's normal speed). */
    private val speechRate: () -> Float = { 1.0f },
    /** The user's chosen pitch for the system voice (1.0 = natural). */
    private val speechPitch: () -> Float = { 1.0f },
    /** The user's engine choice （自動/システム）. */
    private val engineChoice: () -> TtsEngineChoice = { TtsEngineChoice.SYSTEM },
    /** Playback loudness factor for the room's noise level (1.0 = as set). */
    private val speechVolume: () -> Float = { 1.0f },
    /** Pause between sentences, in ms (0 = the engine's own pacing). */
    private val sentencePauseMs: () -> Int = { 0 },
    /** Told why an utterance stayed silent, so it can be shown as a caption. */
    private val onSilent: (String) -> Unit = {},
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
    )

    val available: Boolean get() = route() != TtsRoute.NONE

    private val pending = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    private val appContext = context.applicationContext
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    // The init callback can fire inside the constructor (on failure), before
    // `tts` is assigned, so it's always handled on the next main-loop turn.
    private var engine: String? = null
    private var tts: TextToSpeech = createTts(retried = false)

    /** Build the engine instance (the initializer's and the rebind's one construction site). */
    private fun createTts(retried: Boolean): TextToSpeech =
        TextToSpeech(appContext, { status -> main.post { onInit(status, retried) } }, engine)

    /**
     * Replace a dead engine with a fresh instance (round-9
     * lightweighting, see [TtsRebindPolicy]): the old engine is shut
     * down and a new one created against the same engine name; its
     * init callback re-runs [configure] when it comes up, so the
     * NEXT utterance speaks even when the retried one still lands
     * before the new engine is ready.
     */
    private fun rebindTts() {
        runCatching { tts.stop() }
        runCatching { tts.shutdown() }
        systemAvailable = false
        tts = createTts(retried = false)
    }

    private val startedAt = ConcurrentHashMap<String, Long>()

    private fun onInit(status: Int, retried: Boolean) {
        if (status != TextToSpeech.SUCCESS && !retried) {
            // The system default can name an engine that's no longer installed;
            // fall back to whichever engine is.
            val engine = tts.engines.firstOrNull()?.name
            if (engine != null) {
                tts.shutdown()
                this.engine = engine
                tts = createTts(retried = true)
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
        applySpeechPitch()
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String) {
                // A fixed-phrase cache capture (see FixedPhraseSpeech)
                // is not speech: it must not flip the speaking state.
                if (utteranceId.startsWith(FIXED_CAPTURE_PREFIX)) return
                GadgetState.setSpeaking(true)
                pieceIndexById[utteranceId]?.let { index ->
                    currentPiece = index
                    GadgetState.setSpeechProgress(index + 1, activePieces.size)
                }
                startedAt.remove(utteranceId)?.let { GadgetState.log("発話開始まで ${System.currentTimeMillis() - it} ミリ秒") }
            }
            override fun onDone(utteranceId: String) {
                if (utteranceId.startsWith(FIXED_CAPTURE_PREFIX)) {
                    finishFixedCapture(utteranceId, ok = true)
                    return
                }
                GadgetState.setSpeaking(false)
                current = ""
                if (utteranceId == lastPieceId) GadgetState.clearSpeechProgress()
                pending.remove(utteranceId)?.complete(true)
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String) {
                if (utteranceId.startsWith(FIXED_CAPTURE_PREFIX)) {
                    finishFixedCapture(utteranceId, ok = false)
                    return
                }
                GadgetState.setSpeaking(false)
                current = ""
                if (utteranceId == lastPieceId) GadgetState.clearSpeechProgress()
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

    /**
     * Apply the user's chosen pitch to the system engine; a bad value
     * leaves the engine's pitch alone. Like [applySpeechRate], no
     * availability guard: [configure] calls this before [systemAvailable]
     * flips.
     */
    fun applySpeechPitch() {
        runCatching { tts.setPitch(speechPitch().coerceIn(0.25f, 2.0f)) }
    }

    /** The last silence reason handed to [onSilent]; a new one is only
     * reported when it changes, so a long captions-only evening doesn't
     * re-post the same line for every reply. Reset whenever a voice works. */
    @Volatile
    private var lastSilentReason: String? = null

    private fun noteSilent() {
        val reason = TtsRouting.silentReason(
            choice = engineChoice(),
            systemReady = systemAvailable,
            systemJapanese = systemJapanese,
        ) ?: return
        if (reason != lastSilentReason) {
            lastSilentReason = reason
            onSilent(reason)
        }
    }

    fun speak(rawText: String) {
        // Every utterance is cleaned for the ear (URLs, symbols, Markdown):
        // callers may pass raw reply text, timer labels or alert prose.
        // Captions are set elsewhere and keep the original text.
        val text = Markdown.toSpeech(rawText)
        if (text.isBlank()) return
        when (route()) {
            TtsRoute.SYSTEM -> {
                lastSilentReason = null
                // Fixed phrases (round-7 lightweighting, see
                // FixedPhraseSpeech): an exact-match constant with
                // a finished cache file plays the file instead of
                // synthesising live; without one, this live
                // synthesis is ALSO captured to the cache for the
                // next time. Anything not on the allowlist never
                // reaches either path and is always spoken live.
                if (FixedPhraseSpeech.isFixed(text)) {
                    val cached = FixedPhraseSpeech.fileFor(appContext.cacheDir, text)
                    if (FixedPhraseSpeech.isPlayable(cached) && playFixedFile(cached, text)) return
                    synthesizeFixedToCache(text)
                }
                applySpeechRate()
                applySpeechPitch()
                current = text
                queueSystem(text, waitFor = null)
            }
            TtsRoute.NONE -> noteSilent()
        }
    }

    /** An English voice on the system engine, US first; null when it has none. */
    private fun englishVoice(): android.speech.tts.Voice? =
        runCatching { tts.voices }.getOrNull()
            ?.filter { it.locale.language == "en" }
            ?.sortedBy { if (it.locale == Locale.US) 0 else 1 }
            ?.firstOrNull()

    /** Point the engine at the voice for one segment's language. */
    private fun applySegmentVoice(english: Boolean) {
        if (english) {
            englishVoice()?.let { v -> runCatching { tts.setVoice(v) }; return }
        }
        // The Japanese route: the user's chosen voice, else a Japanese
        // voice, else the language the configure step settled on.
        val voices = runCatching { tts.voices }.getOrNull().orEmpty()
        val chosen = preferredVoiceName()?.takeIf { it.isNotBlank() }
            ?.let { n -> voices.firstOrNull { it.name == n } }
            ?: voices.firstOrNull { it.locale.language == "ja" }
        if (chosen != null) runCatching { tts.setVoice(chosen) }
        else runCatching { tts.setLanguage(Locale.JAPAN) }
    }

    // The system path's sentence queue, kept around so a skip can drop
    // the sentence playing and re-queue the rest (tts.stop() alone would
    // throw the whole reply away).
    @Volatile
    private var activePieces: List<Pair<Boolean, String>> = emptyList()
    private val pieceIndexById = ConcurrentHashMap<String, Int>()

    @Volatile
    private var currentPiece = -1

    @Volatile
    private var lastPieceId: String? = null

    @Volatile
    private var systemWait: CompletableDeferred<Boolean>? = null

    @Volatile
    private var systemParams: android.os.Bundle? = null

    @Volatile
    private var systemPauseMs = 0

    @Volatile
    private var systemHasEnglishVoice = false

    /**
     * Queue [text] on the system engine sentence by sentence, switching
     * voices per language ([SentenceLang]): English sentences get an
     * English voice when the engine has one, Japanese ones the Japanese
     * route. Without an English voice this is a single Japanese utterance,
     * exactly the old behaviour. When [waitFor] is given, it completes
     * with the last segment.
     */
    private fun queueSystem(text: String, waitFor: CompletableDeferred<Boolean>?) =
        queuePieces(SpeechPieces.build(text), waitFor)

    /** Queue pre-split [pieces] (see [SpeechPieces]) on the system engine. */
    private fun queuePieces(pieces: List<Pair<Boolean, String>>, waitFor: CompletableDeferred<Boolean>?) {
        systemHasEnglishVoice = pieces.any { it.first } && englishVoice() != null
        val volume = speechVolume().coerceIn(0f, 1f)
        systemParams = if (volume < 1.0f) {
            android.os.Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, volume) }
        } else {
            null
        }
        // Speak sentence by sentence so the user's pause fits between
        // them; language segments only decide which voice each sentence
        // gets. With no pause set this queues the same sentences the
        // engine would have paced itself.
        activePieces = pieces
        systemPauseMs = SentencePause.clampMs(sentencePauseMs())
        systemWait = waitFor
        currentPiece = -1
        queueRetried = false
        queuePiecesFrom(0)
    }

    /** Whether the current queue already used its one engine rebind (see [TtsRebindPolicy]). */
    @Volatile
    private var queueRetried = false

    /** Queue [activePieces] from index [start]; the first goes with QUEUE_FLUSH. */
    private fun queuePiecesFrom(start: Int) {
        val pieces = activePieces
        if (start > pieces.lastIndex) return
        // A re-queue (skip) replaces the pending waiter's utterance id.
        lastPieceId?.let { pending.remove(it) }
        var attempts = 0
        var failures = 0
        var lastPieceFailed = false
        for ((j, i) in (start..pieces.lastIndex).withIndex()) {
            val (english, piece) = pieces[i]
            if (j > 0 && systemPauseMs > 0) {
                tts.playSilentUtterance(systemPauseMs.toLong(), TextToSpeech.QUEUE_ADD, "pause-${UUID.randomUUID()}")
            }
            applySegmentVoice(english && systemHasEnglishVoice)
            val id = UUID.randomUUID().toString()
            pieceIndexById[id] = i
            startedAt[id] = System.currentTimeMillis()
            if (i == pieces.lastIndex) {
                lastPieceId = id
                systemWait?.let { pending[id] = it }
            }
            val mode = if (j == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            attempts++
            if (tts.speak(piece, mode, systemParams, id) != TextToSpeech.SUCCESS) {
                failures++
                if (i == pieces.lastIndex) lastPieceFailed = true
            }
        }
        // A wholesale failure — every speak call refused — means the
        // engine died mid-life (round-9 lightweighting, see
        // TtsRebindPolicy): rebind ONCE and retry this queue ONCE.
        // The waiter's failure completion below is deferred until
        // the retry has had its chance, so a recovered engine still
        // completes it normally through the utterance callbacks.
        if (attempts > 0 && failures == attempts &&
            TtsRebindPolicy.shouldRebind(queueRetried, TtsRebindPolicy.TTS_ERROR)
        ) {
            queueRetried = true
            lastPieceId?.let { pending.remove(it) }
            rebindTts()
            queuePiecesFrom(start)
            return
        }
        if (lastPieceFailed) {
            lastPieceId?.let { pending.remove(it) }
            systemWait?.complete(false)
        }
    }

    /**
     * The fixed-phrase file player, reused across plays (round-9
     * lightweighting): one MediaPlayer, reset between plays instead
     * of created per phrase. Guarded by [fixedPlayerLock]; on any
     * error the instance is released and dropped, so a broken player
     * is never reused — the next play builds a fresh one.
     */
    private val fixedPlayerLock = Any()
    private var fixedPlayer: android.media.MediaPlayer? = null

    /**
     * Play a fixed phrase's cached synthesis (see
     * [FixedPhraseSpeech]) instead of synthesising it live.
     * Returns false on any failure — the caller then speaks live,
     * exactly as if the cache didn't exist.
     */
    private fun playFixedFile(file: java.io.File, text: String): Boolean {
        synchronized(fixedPlayerLock) {
            val player = fixedPlayer ?: android.media.MediaPlayer().also { fixedPlayer = it }
            return try {
                player.reset()
                player.setDataSource(file.absolutePath)
                player.setAudioAttributes(
                    android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                val volume = speechVolume().coerceIn(0f, 1f)
                player.setVolume(volume, volume)
                player.setOnCompletionListener { p ->
                    GadgetState.setSpeaking(false)
                    current = ""
                    synchronized(fixedPlayerLock) { runCatching { p.reset() } }
                }
                player.setOnErrorListener { p, _, _ ->
                    GadgetState.setSpeaking(false)
                    current = ""
                    synchronized(fixedPlayerLock) {
                        runCatching { p.release() }
                        if (fixedPlayer === p) fixedPlayer = null
                    }
                    true
                }
                player.prepare()
                current = text
                GadgetState.setSpeaking(true)
                player.start()
                true
            } catch (e: Exception) {
                runCatching { player.release() }
                if (fixedPlayer === player) fixedPlayer = null
                false
            }
        }
    }

    /**
     * Capture [text]'s live synthesis to its cache file for next
     * time: the engine renders it to a staging file in the
     * background (no audio plays — synthesizeToFile never speaks),
     * and [finishFixedCapture] renames it into place when the
     * render completes. A capture already in flight is left alone.
     */
    private fun synthesizeFixedToCache(text: String) {
        if (!systemAvailable) return
        val staging = FixedPhraseSpeech.stagingFileFor(appContext.cacheDir, text)
        if (staging.isFile) return
        runCatching {
            staging.parentFile?.mkdirs()
            tts.synthesizeToFile(text, null, staging, FIXED_CAPTURE_PREFIX + FixedPhraseSpeech.fileNameFor(text))
        }
    }

    /** A fixed-phrase capture finished: a good render becomes the cache file; a failed one is dropped. */
    private fun finishFixedCapture(utteranceId: String, ok: Boolean) {
        val name = utteranceId.removePrefix(FIXED_CAPTURE_PREFIX)
        val dir = java.io.File(appContext.cacheDir, FixedPhraseSpeech.DIR_NAME)
        val staging = java.io.File(dir, "$name.tmp")
        val target = java.io.File(dir, name)
        if (ok && staging.isFile && staging.length() > 0L) {
            runCatching {
                if (!staging.renameTo(target)) {
                    staging.copyTo(target, overwrite = true)
                    staging.delete()
                }
            }
        } else {
            runCatching { staging.delete() }
        }
    }

    /** Speak [text] and wait (up to 2 minutes) until it has been said. */
    suspend fun speakAndWait(rawText: String): Boolean {
        // Clean and pre-split on arrival, off the caller's thread
        // (round-6 lightweighting, see SpeechPieces): replies reach
        // here whole rather than streamed, and the cleaning +
        // splitting cost grows with the reply, so both run on a
        // background dispatcher before the first sentence queues.
        val prepared = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val text = Markdown.toSpeech(rawText)
            if (text.isBlank()) null else text to SpeechPieces.build(text)
        } ?: return false
        val (text, pieces) = prepared
        if (route() == TtsRoute.NONE) {
            noteSilent()
            return false
        }
        if (!systemAvailable) return false
        applySpeechRate()
        applySpeechPitch()
        current = text
        val done = CompletableDeferred<Boolean>()
        queuePieces(pieces, waitFor = done)
        return withTimeoutOrNull(120_000) { done.await() } ?: false
    }

    fun stop() {
        tts.stop()
        GadgetState.setSpeaking(false)
        GadgetState.clearSpeechProgress()
        activePieces = emptyList()
        currentPiece = -1
        systemWait = null
        current = ""
        // tts.stop() doesn't call onDone, so release anyone waiting on speakAndWait.
        pending.values.forEach { it.complete(false) }
        pending.clear()
    }

    /**
     * Skip the sentence being read and carry on with the next one: the
     * system engine stops and re-queues from the next sentence. Skipping
     * the last sentence ends the reply, like [stop].
     */
    fun skipSentence() {
        val next = currentPiece + 1
        if (activePieces.isNotEmpty() && next <= activePieces.lastIndex) {
            tts.stop()
            queuePiecesFrom(next)
        } else {
            stop()
        }
    }

    fun shutdown() {
        synchronized(fixedPlayerLock) {
            fixedPlayer?.let { runCatching { it.release() } }
            fixedPlayer = null
        }
        tts.shutdown()
    }

    private companion object {
        /** Utterance id prefix for fixed-phrase cache captures (see [FixedPhraseSpeech]). */
        const val FIXED_CAPTURE_PREFIX = "fixedcache-"
    }
}
