package com.rusty.museecho.gadget

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import java.io.File
import kotlin.concurrent.thread
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer

/**
 * Hands-free wake phrase, spotted on the Echo with Vosk. The recognizer is
 * limited to a grammar of just the phrase plus "[unk]", which keeps it cheap
 * enough to run all day on the Echo's quad A53 and makes false triggers
 * rare. Nothing leaves the device until the phrase is heard.
 *
 * The model (vosk-model-small-ja-0.22, the Japanese small model) lives in
 * the app's external files dir, pushed there with adb, so it isn't baked
 * into the APK. The phrase can be changed in setup, but every word of it
 * must exist in the Japanese model's vocabulary or it can never be heard.
 */
class WakeWord(
    private val modelDir: File,
    private val onWake: () -> Unit,
    private val log: (String) -> Unit,
    /** Heard "stop" on its own; the caller decides whether it means anything. */
    private val onStopWord: () -> Unit = {},
    /** While true (the Echo is speaking), only the full phrase counts, so it can't wake itself. */
    private val strict: () -> Boolean = { false },
    /** A sudden loud bang (a door slam, a dropped pan): far above the room's usual level. */
    private val onLoud: () -> Unit = {},
    /** The TV or music is playing: other voices about, so it needs to be surer. */
    private val noisy: () -> Boolean = { false },
    /** Every buffer's RMS level, for the home screen's mic waveform. */
    private val onLevel: (Double) -> Unit = {},
    /** The audio source that delivered real input last time on this device (see [MicInput]); tried first. */
    private val preferredSource: () -> Int? = { null },
    /** A source delivered real (non-zero) input: remember it as the preferred one. */
    private val onWorkingSource: (Int) -> Unit = {},
    /**
     * The Vosk model finished loading (round-8 lightweighting):
     * the service serialises model expansion at startup — the
     * SenseVoice preload waits for this signal, so the two models
     * never expand at the same time (see GadgetService).
     */
    private val onModelLoaded: () -> Unit = {},
) {
    @Volatile
    private var running = false

    @Volatile
    private var paused = false
    private var worker: Thread? = null
    private var model: Model? = null

    /**
     * The last ~1 s of audio the listener heard, kept apart from the
     * gate's pre-roll (which is consumed by the recognizer itself):
     * the pre-roll handoff for a wake-started note (round-4
     * lightweighting — see GadgetService's pre-roll note). Written
     * only by the listener thread, read from the service thread, so
     * both sides hold [recentLock]; the ring itself is created by
     * [listen] with the chunk size it reads.
     */
    private val recentLock = Object()

    @Volatile
    private var recentRing: ChunkRing? = null

    /**
     * The last ~1 s of heard audio (16 kHz mono PCM16), oldest first,
     * or empty when the listener hasn't run. Mostly the wake phrase
     * itself plus whatever was said right around it — the caller
     * decides what it may be used for (never the transcribed text:
     * the phrase must not end up in the note's words).
     */
    fun recentAudio(): ByteArray {
        val ring = recentRing ?: return ByteArray(0)
        // One copy, not two (round-8 lightweighting, see
        // ChunkRing.copyOut): the snapshot-then-join shape copied
        // every pre-roll chunk twice on every wake.
        return synchronized(recentLock) { ring.copyOut() }
    }

    /**
     * The room's background level (RMS), learned from the quiet stretches the
     * listener hears; hands-free notes measure speech against it.
     */
    @Volatile
    var noiseFloor = DEFAULT_FLOOR
        private set

    val modelPresent: Boolean get() = File(modelDir, "am").isDirectory && File(modelDir, "graph").isDirectory

    /**
     * How readily it wakes: the volume gate (RMS floor, and multiple of the
     * room's background) and whether the phrase's last word alone counts.
     */
    /**
     * [minConf]: how sure Vosk must be of every word of the phrase (its per-word confidence) on
     * a finished utterance. LOW is the strictest; HIGH wakes most easily.
     */
    enum class Sensitivity(val label: String, val gateRms: Double, val overFloor: Double, val lastWordAlone: Boolean, val minConf: Double) {
        LOW("厳しめ", 180.0, 2.5, false, 0.92),
        MEDIUM("標準", 120.0, 2.0, false, 0.85),
        HIGH("敏感", 90.0, 1.8, true, 0.76),
    }

    @Volatile
    private var sensitivity = Sensitivity.HIGH

    /**
     * The segment gate's false-trigger backoff (round-9
     * lightweighting, see [GateBackoff]): the service reports wakes
     * that heard no speech and turns that did hear speech; the
     * listen loop reads the current boost into its gate per chunk.
     */
    private val gateBackoff = GateBackoff()

    /** A wake ended with no speech heard (the service's no-speech-wake path). */
    fun noteNoSpeechWake(nowMs: Long = System.currentTimeMillis()) = gateBackoff.onNoSpeechWake(nowMs)

    /** A turn actually heard speech: any gate tightening ends. */
    fun noteSpeechHeard() = gateBackoff.onSpeech()

    /** Low-memory mode (see [WakeMemory]): smaller buffers, and the model
     * is unloaded whenever listening stops. Set by the latest [start]. */
    @Volatile
    private var lowMemory = false

    /**
     * Start listening for [phrase] — and for the optional second phrase
     * [phrase2]: either one wakes the Echo. Returns an error message, or
     * null when it's listening.
     */
    @SuppressLint("MissingPermission") // the caller checks RECORD_AUDIO
    fun start(phrase: String, sensitivity: Sensitivity = Sensitivity.HIGH, phrase2: String = "", lowMemory: Boolean = false): String? {
        this.sensitivity = sensitivity
        this.lowMemory = lowMemory
        stop()
        if (!modelPresent) return "音声モデルがありません（vosk-model-small-ja-0.22 をアプリの files フォルダに vosk-model として置いてください）"
        val words = phraseWords(phrase)
        if (words.isEmpty()) return "ウェイクフレーズが空です"
        // A second phrase that tokenises to the same words adds nothing.
        val words2 = phraseWords(phrase2).takeIf { it.isNotEmpty() && it != words }
        // Either kana script wakes it: the model's vocabulary mixes
        // scripts (ねえ / ミューズ), so the typed spelling must not matter.
        val phrases = KanaVariants.expand(listOfNotNull(words, words2))
        val targets = phrases.map { it.joinToString(" ") }
        // The first word ("ねえ") is short and often heard as noise; at the most
        // eager sensitivity a phrase's last word alone also counts. A one-word
        // phrase needs no short target: the whole phrase is that word.
        val shortTargets = phrases.map { shortTargetFor(it, sensitivity) }
        running = true
        paused = false
        worker = thread(name = "wake-word", isDaemon = true) {
            // The capture loop is an audio-path thread (round-5
            // lightweighting): it runs at audio priority so a busy
            // UI can't starve the microphone read.
            AudioThreads.pinAudioPriority()
            try {
                LibVosk.setLogLevel(LogLevel.WARNINGS)
                val m = model ?: Model(modelDir.absolutePath).also { model = it }
                // Loaded (or already resident): the startup
                // serialisation gate may proceed (round-8).
                onModelLoaded()
                listen(m, phrases, targets, shortTargets)
            } catch (e: Throwable) {
                log("wake word stopped: ${e.message}")
                running = false
            }
        }
        log("listening for \"${targets.joinToString("\" / \"")}\" (${sensitivity.label.lowercase()} sensitivity)")
        return null
    }

    /**
     * Music or radio is playing (round-5 lightweighting): while it
     * is, the listener's grammar narrows to just the wake phrases,
     * their short targets, the stop word and [unk] — the everyday
     * distractor words are dropped, which is most of the grammar,
     * so each utterance Vosk scores is cheaper and song lyrics or
     * radio speech have fewer wrong places to land. The recognizer
     * is rebuilt with the narrowed grammar when this flips, and
     * with the full grammar when playback stops. Set from the
     * service's playback state; cheap and idempotent.
     */
    @Volatile
    private var playbackNarrow = false

    fun setPlaybackActive(active: Boolean) {
        playbackNarrow = active
    }

    /**
     * Quiet hours (round-7 lightweighting): while they run, the
     * grammar narrows further than playback's — to the stop family
     * alone (see [grammarEntriesStopOnly]) — reusing the same
     * recognizer-rebuild mechanism as [setPlaybackActive]. The
     * service currently stops the listener outright in quiet hours
     * (see GadgetService.applyWakeWord), so this is the grammar the
     * listener would use if it is ever running then (a temporarily
     * skipped quiet window, a settings change mid-window): only
     * "stop" needs hearing overnight, and it is the cheapest
     * grammar the recognizer can run. The full grammar returns when
     * quiet hours end. Cheap and idempotent, like the playback flag.
     */
    @Volatile
    private var quietNarrow = false

    fun setQuietHoursActive(active: Boolean) {
        quietNarrow = active
    }

    /** Where the built wake grammars are cached between starts (see [GrammarCache]). */
    private val grammarCacheDir: File = File(modelDir.parentFile ?: modelDir, "wake-grammar-cache")

    /**
     * The microphone this listener just stopped because the wake
     * phrase fired (round-5 lightweighting): parked instead of
     * released, so the note recorder can take the already-open
     * device over (see [takeParkedMic]) instead of the handoff
     * paying a close + reopen — on this HAL the reopen is the slow,
     * sometimes flaky part. The parked record is STOPPED, not
     * recording: it captures nothing while it waits.
     */
    private val parkedMic = TimedParking<MicInput.Opened>(PARK_TTL_MS)

    /**
     * Take the parked microphone (see [parkedMic]), or null when
     * none is parked. Whoever takes it owns releasing it.
     */
    fun takeParkedMic(): MicInput.Opened? = parkedMic.take()

    @SuppressLint("MissingPermission")
    private fun listen(m: Model, phrases: List<List<String>>, targets: List<String>, shortTargets: List<String?>) {
        // The recognizer is rebuilt in place when the playback
        // grammar flips (see setPlaybackActive): Vosk fixes the
        // grammar at construction, so a flip means a new Recognizer
        // over the same model — cheap next to loading the model.
        var rec: Recognizer? = null
        // The grammar mode the resident recognizer was built with:
        // 0 = full, 1 = playback-narrowed, 2 = quiet-hours (stop only).
        var recMode: Int? = null
        // The wake model's stamp for the grammar cache (see
        // GrammarCache): computed once per listen() run, so a model
        // swapped while the listener is down invalidates the cache.
        val modelStamp = GrammarCache.modelStamp(modelDir)
        // The grammar entries for a mode: 0 = full, 1 = playback-
        // narrowed, 2 = quiet-hours (stop only). Everyday words sit
        // alongside the phrases so ordinary speech has somewhere
        // else to land, instead of being squeezed into the closest
        // thing to a phrase — except while music/radio plays, when
        // the grammar narrows to the phrases alone, and in quiet
        // hours, when it narrows to the stop word alone.
        fun entriesForMode(mode: Int): List<String> = when (mode) {
            2 -> grammarEntriesStopOnly()
            1 -> grammarEntriesMulti(phrases, sensitivity, includeDistractors = false)
            else -> grammarEntriesMulti(phrases, sensitivity, includeDistractors = true)
        }
        // Precompile ALL variants now (round-12 lightweighting, see
        // GrammarCache.precompileAll): this start is where the word
        // set / model state is newest, so every mode's grammar is
        // built (or read back) here and cached in memory and on
        // disk. A mode flip below then only ever swaps to a cached
        // grammar — it never builds one mid-listen.
        GrammarCache.precompileAll(grammarCacheDir, listOf(entriesForMode(0), entriesForMode(1), entriesForMode(2)), modelStamp) { entries ->
            JsonArray(entries.map { JsonPrimitive(it) }).toString()
        }
        fun currentRec(): Recognizer {
            val mode = when {
                quietNarrow -> 2
                playbackNarrow -> 1
                else -> 0
            }
            val cur = rec
            if (cur != null && recMode == mode) return cur
            cur?.close()
            val entries = entriesForMode(mode)
            // The built grammar is cached on disk (round-7
            // lightweighting, see GrammarCache): an unchanged word
            // set over an unchanged model reads it back instead of
            // rebuilding it at every start and every mode flip.
            val grammar = GrammarCache.grammar(grammarCacheDir, entries, modelStamp) {
                JsonArray(entries.map { JsonPrimitive(it) }).toString()
            }
            val r = Recognizer(m, RATE.toFloat(), grammar)
            r.setWords(true)
            rec = r
            recMode = mode
            return r
        }
        val bufBytes = WakeMemory.audioBufferBytes(
            AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), lowMemory)
        val chunk = ByteArray(RATE / 10 * 2) // 100 ms
        var record: AudioRecord? = null
        // MicInput source fallback: the remembered working source goes
        // first, the rest follow; a path that delivers only digital zeros
        // is reopened on the next source (see DeadInputDetector).
        val sourceOrder = MicInput.order(preferredSource())
        var openFromIndex = 0
        var currentIndex = 0
        var currentSource: Int? = null
        var sourceWorks = false
        var deadStrikes = 0
        var detectionOff = false
        val detector = DeadInputDetector()
        // Volume gate: in a quiet room Vosk sees nothing at all. Recent chunks
        // are kept so the start of the phrase isn't clipped when sound begins.
        // The pre-roll is a ring of pre-allocated buffers (round-3
        // lightweighting): it used to copyOf every 100 ms chunk it
        // heard, all day — the ring allocates once, here, and the
        // steady-state listen loop allocates nothing per buffer.
        val preRoll = ChunkRing(WakeMemory.preRollChunks(lowMemory), chunk.size)
        // The pre-Vosk segment gate (round-7 lightweighting, see
        // SpeechSegmentGate): Vosk is fed only once the sound has
        // proven to be a sustained segment, not a single loud chunk.
        // Its pre-roll size matches the ring above, so the onset
        // that opens the gate is replayed whole, never clipped.
        val segmentGate = SpeechSegmentGate()
        // Silence batching on the feed path (round-10
        // lightweighting, see SilenceBatcher): consecutive
        // pure-silence chunks are held in this pre-allocated ring
        // and handed to Vosk in one acceptWaveForm call instead of
        // one per chunk; speech chunks flush it and feed per-frame
        // exactly as before.
        val silenceBatcher = SilenceBatcher()
        val silenceBatch = ChunkRing(SilenceBatcher.MAX_CHUNKS, chunk.size)
        // The handoff ring (see recentAudio): the last ~1 s heard,
        // whatever the gate did with it.
        val recent = ChunkRing(RECENT_CHUNKS, chunk.size)
        recentRing = recent
        var feedUntil = 0L
        try {
            while (running) {
                if (paused) {
                    // A parked microphone nobody took (the wake turn
                    // didn't start, or started without it) is released
                    // once it goes stale; a fresh one is kept for the
                    // reopen below instead of being thrown away.
                    parkedMic.expired(System.currentTimeMillis())?.let {
                        runCatching { it.record.release() }
                    }
                    // Give the microphone back while a push-to-talk note records.
                    record?.let { it.stop(); it.release() }
                    record = null
                    Thread.sleep(100)
                    continue
                }
                val r = record ?: run {
                    // Reclaim this wake's own parked microphone first
                    // (the wake turn failed and listening resumes): it
                    // is the same device, already initialised on a
                    // source that demonstrably delivers input.
                    parkedMic.expired(System.currentTimeMillis())?.let {
                        runCatching { it.record.release() }
                    }
                    val parked = parkedMic.takeIfFresh(System.currentTimeMillis())
                    val reclaimed = parked?.takeIf {
                        runCatching { it.record.startRecording() }.isSuccess
                    }
                    if (parked != null && reclaimed == null) {
                        runCatching { parked.record.release() }
                    }
                    val opened = reclaimed ?: run {
                        val fresh = MicInput.openFrom(sourceOrder, openFromIndex, RATE, bufBytes, log)
                            ?: throw IllegalStateException("マイクを開けませんでした")
                        fresh.record.startRecording()
                        fresh
                    }
                    currentRec().reset()
                    record = opened.record
                    currentIndex = opened.index
                    currentSource = opened.source
                    sourceWorks = reclaimed != null
                    detector.reset(System.currentTimeMillis())
                    opened.record
                }
                val n = r.read(chunk, 0, chunk.size)
                if (n < 0) {
                    // The audio server restarted (or the mic went away): reopen it,
                    // starting from the source that was in use.
                    log("microphone lost ($n); reopening")
                    r.release()
                    record = null
                    openFromIndex = currentIndex
                    Thread.sleep(1_000)
                    continue
                }
                if (n == 0) continue
                val now = System.currentTimeMillis()
                // Dead-input detection: an unbroken run of exact zeros means
                // this source path is dead on this HAL (a working mic in a
                // silent room still makes non-zero ADC noise). Switch to the
                // next source instead of listening to nothing forever.
                if (MicInput.isAllZero(chunk, n)) {
                    if (!detectionOff && detector.onChunk(true, now)) {
                        deadStrikes++
                        log("マイク入力が無音（デジタルゼロ）のままです（音源： ${currentSource?.let { MicInput.sourceName(it) } ?: "不明"}）。別の音源で開き直します")
                        runCatching { r.stop() }
                        r.release()
                        record = null
                        preRoll.clear()
                        openFromIndex = (currentIndex + 1) % sourceOrder.size
                        if (deadStrikes > sourceOrder.size) {
                            // Every source has been tried and stayed dead:
                            // settle on the next one that opens rather than
                            // cycling (and logging) forever. Real input
                            // re-arms detection below.
                            detectionOff = true
                            log("どの音源でもマイク入力が得られませんでした")
                        }
                        continue
                    }
                } else {
                    if (detectionOff) {
                        // The path came alive after all: re-arm detection.
                        detectionOff = false
                        detector.reset(now)
                    }
                    detector.onChunk(false, now)
                    if (!sourceWorks) {
                        sourceWorks = true
                        deadStrikes = 0
                        currentSource?.let { src ->
                            log("マイク入力を確認しました（音源： ${MicInput.sourceName(src)}）")
                            if (preferredSource() != src) onWorkingSource(src)
                        }
                    }
                }
                val level = rms(chunk, n)
                synchronized(recentLock) { recent.push(chunk, n) }
                onLevel(level)
                if (level > maxOf(LOUD_RMS, noiseFloor * 12)) onLoud()
                // Track the floor: fall fast toward quiet, rise slowly with steady noise (a fan, a TV).
                noiseFloor = if (level < noiseFloor) noiseFloor * 0.7 + level * 0.3 else noiseFloor * 0.995 + level * 0.005
                noiseFloor = noiseFloor.coerceIn(5.0, 2_000.0)
                // The volume judgement is the existing one (the
                // sensitivity's floor against the room's); the
                // segment gate decides whether it may open the feed:
                // a lone loud chunk (a door, a cup) never does, a
                // sustained segment does — and when it opens, the
                // pre-roll replay below hands Vosk the onset whole.
                // The false-trigger backoff (round-9 lightweighting,
                // see GateBackoff): after repeated no-speech wakes the
                // gate temporarily demands a longer sustained segment.
                segmentGate.sustainedBoost = gateBackoff.sustainedBoost(now)
                val decision = segmentGate.onFrame(
                    WakeGate.isLoud(level, sensitivity.gateRms, noiseFloor, sensitivity.overFloor))
                if (decision != SpeechSegmentGate.Decision.BLOCKED) {
                    if (now >= feedUntil) {
                        // Waking from quiet: replay the pre-roll first.
                        // acceptWaveForm consumes each buffer before
                        // the next push can reuse its slot.
                        currentRec().reset()
                        // A fresh utterance starts here: any silence
                        // still batched belongs to the old one.
                        silenceBatcher.reset()
                        silenceBatch.clear()
                        val gateRec = currentRec()
                        preRoll.forEachInOrder { buf, len -> gateRec.acceptWaveForm(buf, len) }
                    }
                    feedUntil = now + HOLD_MS
                }
                if (now >= feedUntil) {
                    preRoll.push(chunk, n)
                    continue
                }
                preRoll.clear()
                // Judge one finished utterance (the recogniser's
                // final result): the stop word, or the wake phrase
                // at the required confidence. True when the phrase
                // was heard (the microphone is then parked and the
                // listener paused, exactly as this code has always
                // done inline). A local function since round 10:
                // the silence batching below can surface a final
                // result from the batch flush itself, and that
                // result must be judged BEFORE the frame that
                // flushed it is fed as the next utterance's start.
                fun processFinalResult(): Boolean {
                val json = currentRec().result
                val text = textOf(json, "text").trim()
                // "stop" only as a whole utterance, so it isn't picked out of a longer phrase.
                if (text == STOP_WORD) {
                    onStopWord()
                    return false
                }
                // The bar follows the calibrated room (round-6
                // lightweighting, see WakeAcceptance): a noisier
                // floor raises it, a quieter one lowers it, within
                // clamps. The transient noisy() bump stays — it
                // judges this moment's loudness, not the room's.
                val need = WakeAcceptance.requiredConfidence(sensitivity.minConf, noiseFloor) +
                    if (noisy()) 0.05 else 0.0
                // Either phrase wakes it; each is judged the same way.
                var heard = false
                var best: Double? = null
                for ((i, target) in targets.withIndex()) {
                    val full = phraseConfidence(json, target.split(' '))
                    if (full != null) {
                        if (best == null || full > best) best = full
                        if (full >= need) heard = true
                    }
                    // The last word alone (Eager only): must be the whole utterance, and surer still.
                    val short = shortTargets.getOrNull(i)
                    if (short != null && !strict() && text == short) {
                        val alone = phraseConfidence(json, listOf(short))
                        if (alone != null) {
                            if (best == null || alone > best) best = alone
                            if (alone >= minOf(0.97, need + 0.12)) heard = true
                        }
                    }
                }
                if (!heard && best != null) {
                    log("wake word: heard \"$text\" but only %.0f%% sure; ignored".format(100 * best))
                }
                if (heard) {
                    currentRec().reset()
                    silenceBatcher.reset()
                    silenceBatch.clear()
                    // Park the microphone for the note recorder
                    // (round-5 lightweighting): stop it but don't
                    // release it, so startTalking can adopt the
                    // already-open device instead of reopening it.
                    // The local reference is dropped, so neither the
                    // paused branch nor the finally below releases
                    // what the recorder now owns (or will reclaim
                    // here on resume if nobody takes it).
                    val live = record
                    if (live != null) {
                        runCatching { live.stop() }
                        parkedMic.park(
                            MicInput.Opened(live, currentSource ?: android.media.MediaRecorder.AudioSource.DEFAULT, currentIndex),
                            now,
                        )
                        record = null
                    }
                    // Pause first, so the note recorder gets the microphone straight away.
                    paused = true
                    onWake()
                }
                return heard
                }
                // Silence batching (round-10, see SilenceBatcher):
                // a pure-silence chunk (its RMS under the floor
                // every stage treats as silence) is held and fed
                // in one joined call; anything louder flushes the
                // batch first and feeds per-frame. The samples Vosk
                // sees are identical either way — it is a stream —
                // so recognition results cannot change; only the
                // number of JNI calls does. Partial results are
                // never read on this path (only final results,
                // judged by processFinalResult), so there is no
                // partial-text check to throttle, and a final is
                // judged on the very frame that produces it,
                // exactly as before.
                if (silenceBatcher.onFrame(level < VoiceTrim.SPEECH_RMS_MIN) == SilenceBatcher.Action.BUFFER) {
                    silenceBatch.push(chunk, n)
                    continue
                }
                var batchFinal = false
                if (silenceBatch.size > 0) {
                    val joined = silenceBatch.copyOut()
                    silenceBatch.clear()
                    batchFinal = currentRec().acceptWaveForm(joined, joined.size)
                }
                if (batchFinal) {
                    // The batch's trailing silence ended an
                    // utterance: judge that result first, then —
                    // unless it woke us — feed this frame as the
                    // next utterance's start.
                    if (!processFinalResult() && currentRec().acceptWaveForm(chunk, n)) {
                        processFinalResult()
                    }
                    continue
                }
                // Only finished utterances count (partial results are guesses that change as you speak),
                // and only when Vosk is sure of every word of the phrase.
                if (!currentRec().acceptWaveForm(chunk, n)) continue
                processFinalResult()
            }
        } finally {
            record?.let { runCatching { it.stop() }; it.release() }
            rec?.close()
        }
    }

    /**
     * Silent check that the recogniser can spot [phrase]: feeds it [pcm16k]
     * (mono 16 kHz samples) and returns what it heard with the same grammar
     * the listener uses.
     */
    fun recognise(phrase: String, pcm16k: ShortArray): String = recogniseWithConfidence(phrase, pcm16k).first

    /** Like the listener (same grammar, distractors included): what it heard, and how sure it was of the phrase. */
    fun recogniseWithConfidence(phrase: String, pcm16k: ShortArray): Pair<String, Double?> {
        if (!modelPresent) return "(音声モデルがありません)" to null
        val words = phraseWords(phrase)
        val m = synchronized(this) { model ?: Model(modelDir.absolutePath).also { model = it } }
        val entries = (listOf(words.joinToString(" "), STOP_WORD) + DISTRACTORS.filter { it !in words } + "[unk]").distinct()
        val grammar = JsonArray(entries.map { JsonPrimitive(it) }).toString()
        return Recognizer(m, RATE.toFloat(), grammar).use { rec ->
            rec.setWords(true)
            val bytes = java.nio.ByteBuffer.allocate(pcm16k.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            pcm16k.forEach { bytes.putShort(it) }
            rec.acceptWaveForm(bytes.array(), bytes.position())
            val json = rec.finalResult
            textOf(json, "text") to phraseConfidence(json, words)
        }
    }

    /** Offline transcription of a voice note (16 kHz mono PCM16 bytes), with no grammar limit. */
    fun transcribe(pcm16le: ByteArray): String {
        if (!modelPresent) return ""
        val m = synchronized(this) { model ?: Model(modelDir.absolutePath).also { model = it } }
        return Recognizer(m, RATE.toFloat()).use { rec ->
            var off = 0
            while (off < pcm16le.size) {
                val n = minOf(8_000, pcm16le.size - off)
                rec.acceptWaveForm(pcm16le.copyOfRange(off, off + n), n)
                off += n
            }
            textOf(rec.finalResult, "text")
        }
    }

    /**
     * The post-download check: load the model from disk exactly as the
     * listener will, build a recogniser and run a second of silence through
     * it. Returns null when the whole pipeline works, else why not. Uses a
     * throwaway [Model] — the listener's cached one may predate the
     * download this is checking. Call on a worker thread (loading takes a
     * moment, and on a 1 GB device it is the listener's memory twice over
     * for that moment).
     */
    fun testLoad(): String? {
        if (!modelPresent) return "音声モデルがありません"
        return try {
            LibVosk.setLogLevel(LogLevel.WARNINGS)
            val m = Model(modelDir.absolutePath)
            try {
                Recognizer(m, RATE.toFloat()).use { rec ->
                    rec.acceptWaveForm(ByteArray(RATE * 2), RATE * 2) // one second of silence
                    rec.finalResult
                }
            } finally {
                m.close()
            }
            null
        } catch (e: Throwable) {
            "モデルを読み込めませんでした： ${e.message ?: "不明なエラー"}"
        }
    }

    /** Hand the microphone over (e.g. to push-to-talk); [resume] takes it back. */
    fun pause() {
        paused = true
    }

    fun resume() {
        paused = false
    }

    val listening: Boolean get() = running

    fun stop() {
        running = false
        worker?.join(1500)
        worker = null
        // A parked microphone that was never adopted is still ours.
        parkedMic.clear()?.let { runCatching { it.record.release() } }
        // Low-memory mode: don't keep the model resident between runs;
        // the next start pays a reload from disk instead (see WakeMemory).
        if (WakeMemory.releaseModelOnStop(lowMemory)) {
            model?.close()
            model = null
        }
    }

    fun release() {
        stop()
        model?.close()
        model = null
    }

    companion object {
        // Compiled once (round-8 lightweighting): phrase splitting
        // runs at every listener start and settings change.
        private val WORD_SPLIT = Regex("[^\\p{L}']+")
        /** RMS (16-bit) that counts as a bang, whatever the room's floor. */
        const val LOUD_RMS = 4_000.0

        const val RATE = 16_000
        const val MODEL_DIR_NAME = "vosk-model"
        const val STOP_WORD = "ストップ"

        /**
         * Split a wake phrase into the tokens the Japanese Vosk model emits:
         * words separated by anything that isn't a letter. Unlike the original
         * ASCII-only split, \p{L} keeps kana and kanji, so "ねえ ミューズ"
         * becomes ["ねえ", "ミューズ"] and the one-word phrase "ミューズ"
         * stays a single token.
         */
        fun phraseWords(phrase: String): List<String> =
            phrase.lowercase().split(WORD_SPLIT).filter { it.isNotBlank() }

        /**
         * At the most eager sensitivity the phrase's last word alone can wake
         * the Echo — but only for multi-word phrases of a long enough last
         * word. A one-word phrase returns null: it is already just that word,
         * and [phraseConfidence] matches it as the whole phrase.
         */
        fun shortTargetFor(words: List<String>, sensitivity: Sensitivity): String? {
            val last = words.lastOrNull() ?: return null
            return last.takeIf { sensitivity.lastWordAlone && words.size > 1 && it.length >= 3 }
        }

        /** The Vosk grammar for the listener: the phrase, its short target, the stop word, distractors, [unk]. */
        fun grammarEntries(words: List<String>, sensitivity: Sensitivity): List<String> =
            grammarEntriesMulti(listOf(words), sensitivity)

        /**
         * The grammar for one or two phrases: every phrase, every short
         * target, the stop word, distractors, [unk]. (A separate name, not
         * an overload: List<String> and List<List<String>> erase to the
         * same JVM signature.)
         *
         * With [includeDistractors] false — the playback-narrowed
         * grammar (round-5 lightweighting) — only the phrases, their
         * short targets, the stop word and [unk] remain.
         */
        fun grammarEntriesMulti(phrases: List<List<String>>, sensitivity: Sensitivity, includeDistractors: Boolean = true): List<String> {
            val usable = phrases.filter { it.isNotEmpty() }
            val targets = usable.map { it.joinToString(" ") }
            val shorts = usable.mapNotNull { shortTargetFor(it, sensitivity) }
            val allWords = usable.flatten()
            return (targets + shorts + listOf(STOP_WORD) +
                (if (includeDistractors) DISTRACTORS.filter { it !in allWords } else emptyList()) +
                "[unk]").distinct()
        }

        /**
         * The quiet-hours grammar (round-7 lightweighting): the
         * stop family alone plus [unk] — overnight, stopping speech
         * is the only thing the listener needs to hear (see
         * [setQuietHoursActive]).
         */
        fun grammarEntriesStopOnly(): List<String> = listOf(STOP_WORD, "[unk]")

        /** Root-mean-square level of 16-bit little-endian PCM, 0..32768. */
        /** The shared computation (round-6 lightweighting, see PcmEnergy). */
        fun rms(pcm: ByteArray, n: Int): Double = PcmEnergy.rmsLeBytes(pcm, 0, n)

        /** About -45 dBFS: quieter than speech across a room, louder than the Echo's idle noise floor. */
        const val HOLD_MS = 2_500L
        const val DEFAULT_FLOOR = 60.0
        const val PRE_ROLL_CHUNKS = 8

        /** 100 ms chunks in the handoff ring: ~1 s of heard audio (see recentAudio). */
        const val RECENT_CHUNKS = 10

        /** How long a parked microphone stays adoptable after a wake (see [TimedParking]). */
        const val PARK_TTL_MS = 5_000L

        /** Common Japanese words for the grammar, so speech that isn't the phrase doesn't get forced into it. */
        val DISTRACTORS = listOf("はい", "いいえ", "うん", "あの", "えっと", "今日", "明日", "昨日", "天気", "音楽", "テレビ",
            "電気", "ちょっと", "すごい", "ニュース", "ラジオ", "タイマー", "アラーム", "おはよう", "こんにちは", "ありがとう",
            "ミュージック", "ミュージアム", "ミュージカル", "ニュースを", "つけて", "消して", "止めて", "教えて", "調べて")

        /**
         * The lowest per-word confidence of [phrase] in a final result (with words on), or null
         * if the phrase isn't in it.
         */
        fun phraseConfidence(json: String, phrase: List<String>): Double? {
            val arr = (runCatching { Json.parseToJsonElement(json) }.getOrNull() as? JsonObject)?.get("result") as? JsonArray ?: return null
            val words = arr.mapNotNull { e ->
                val o = e as? JsonObject ?: return@mapNotNull null
                val w = (o["word"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                w to ((o["conf"] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull() ?: 0.0)
            }
            if (phrase.isEmpty()) return null
            for (i in 0..words.size - phrase.size) {
                if (phrase.indices.all { words[i + it].first == phrase[it] }) return phrase.indices.minOf { words[i + it].second }
            }
            return null
        }

        private fun textOf(json: String, key: String): String =
            ((runCatching { Json.parseToJsonElement(json) }.getOrNull() as? JsonObject)?.get(key) as? JsonPrimitive)
                ?.contentOrNull.orEmpty()
    }
}
