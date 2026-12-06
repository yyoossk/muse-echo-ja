package com.rusty.museecho.gadget

import android.app.ActivityManager
import android.content.Context
import android.os.Process
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import java.io.File

/** Recogniser tuning for [SenseVoiceEngine], kept free of sherpa types so it stays unit-testable. */
object SenseVoiceConfig {
    const val MIN_THREADS = 2
    const val MAX_THREADS = 4

    /** At or above this length a note counts as long for thread choice (see [threadsFor]). */
    const val LONG_NOTE_SECONDS = 20

    /** Decode threads for a device with [cores] cores: use them, but never starve the rest of the app. */
    fun threadsFor(cores: Int): Int = cores.coerceIn(MIN_THREADS, MAX_THREADS)

    /**
     * Decode threads for a note of [seconds] seconds on a [cores]-core
     * device (round-2 lightweighting): a short note gets the minimum —
     * sherpa's parallel sections cost more in synchronisation than
     * they save on a few seconds of audio — and a long one gets the
     * device's full share. The count is fixed when the recogniser is
     * built (sherpa takes it in the config), so this is applied at
     * build time: a resident recogniser built for one class serves
     * the next note as-is rather than paying a 239 MB reload to
     * re-thread for it.
     */
    fun threadsFor(cores: Int, seconds: Int): Int =
        if (seconds >= LONG_NOTE_SECONDS) threadsFor(cores) else MIN_THREADS.coerceAtMost(threadsFor(cores))

    /** Threads for a streamed segment decode (round-7): few — segments are small and arrive in a stream. */
    const val STREAMING_THREADS = 2

    /**
     * Decode threads by PATH (round-7 lightweighting): a one-shot
     * recogniser is built with the device's full share
     * ([threadsFor] — the cores, clamped to 2..4), because the
     * one-shot decode is the only work in flight and its latency
     * is the user's wait; a streaming recogniser is built with
     * [STREAMING_THREADS], because its segments are small, arrive
     * while the user is still talking, and extra threads there
     * mostly contend with the recorder. ThermalPolicy's reduction
     * still applies on top of either, at recogniser build time.
     */
    fun threadsForPath(cores: Int, streaming: Boolean): Int =
        if (streaming) minOf(STREAMING_THREADS, threadsFor(cores)) else threadsFor(cores)
}

/**
 * The sherpa-onnx side of on-device transcription: SenseVoice,
 * Japanese fixed, inverse text normalisation on. This is what lets a
 * voice turn be sent to Muse as Japanese text instead of audio: the
 * server-side transcription hears the user's Japanese as English, the
 * on-device model's text never goes through it.
 *
 * Round-2 process split: this class runs ONLY in the ":stt" process
 * ([SttService]). The main process talks to it through [SenseVoice]'s
 * IPC facade and never loads the sherpa native library itself — a
 * decode stall or OOM in here costs this process, not the app the
 * user is looking at.
 *
 * Speed shape:
 *  - The recogniser is preloaded once the service is up ([preload])
 *    and kept resident, so a note doesn't pay the 239 MB model load;
 *    it is released again under system memory pressure
 *    ([releaseForTrim]), after a short idle ([releaseIfIdle], driven
 *    by [SttService]'s own ticker — sooner when memory is tight), or
 *    when memory is too tight to decode safely ([SenseVoiceMemory]).
 *  - Only the speech in a note is decoded: the caller hands over
 *    audio already trimmed by [VoiceTrim] / the recorder's live trim,
 *    and [VoiceChunks] cuts a long note at silence into bounded
 *    ranges; each range is converted to float samples and decoded in
 *    turn, so no more than one chunk's samples are ever held (a
 *    second recogniser instance would double the model's memory, so
 *    the chunks stay sequential on the one recogniser).
 *  - The decode runs at audio thread priority ([transcribe]) so the
 *    rest of the device doesn't starve it mid-note.
 *  - Decode threads follow the note's length at recogniser build
 *    time ([SenseVoiceConfig.threadsFor]).
 *
 * The model loads from file paths only — nothing in this class (or
 * anywhere in the app) ever holds the model file's bytes in memory.
 * sherpa-onnx 1.13.8's Java API exposes no memory-mapping option for
 * model loading (its OfflineModelConfig carries paths, tokens,
 * provider and thread count, nothing else), so the mapping question
 * ends at the library's own file reads.
 *
 * It is entirely separate from the Vosk wake-word listener: this
 * class owns its recogniser and the SenseVoice model files, Vosk
 * owns its model and recognisers, and neither touches the other's
 * files or native handles.
 *
 * Call [transcribe] / [preload] on a background thread: loading the
 * model and decoding both take real time.
 */
object SenseVoiceEngine {
    private val lock = Any()

    /**
     * Use/release exclusion for the resident recogniser (round-3
     * lightweighting): decodes hold the read side for their whole
     * run, [release] takes the write side, so a memory-pressure
     * release can never free the native recogniser out from under
     * a decode in flight (a use-after-release in native code is a
     * crash, not an exception). The swap path inside [recognizer]
     * already released the old recogniser before building its
     * replacement — the two are never resident at once — and this
     * lock extends the same guarantee across threads: a rebuild
     * triggered by a file-stamp change also waits for any decode
     * still using the old one, because [recognizer] is only ever
     * called with the read side held.
     */
    private val useLock = java.util.concurrent.locks.ReentrantReadWriteLock()

    private var recognizer: OfflineRecognizer? = null

    /** (model length, model mtime, tokens length, threads) of the files [recognizer] was built from. */
    private var stamp: LongArray? = null

    /** Whether a recogniser is currently resident (the :stt idle exit asks, see [SttIdleExit]). */
    val recognizerResident: Boolean get() = recognizer != null

    /**
     * Why the most recent [transcribe] produced no text, as a
     * [SttFailure] code — read by [SttService] right after the
     * decode on the same thread, so the client can show the stage
     * that failed instead of the old generic line. Reset at the
     * start of every [transcribe]; only the known stages set it
     * (a decode that threw is reported by the service itself).
     */
    @Volatile
    var lastDecodeFailure: Int = SttFailure.NONE
        internal set

    /** When the recogniser last finished (or started) real work; 0 = not resident / never used. */
    @Volatile
    private var lastUsedMs = 0L

    /**
     * Transcribe 16 kHz mono PCM16 (little-endian, the [VoiceRecorder]
     * format without its WAV header) into Japanese text. The audio is
     * expected pre-trimmed by the caller ([VoiceTrim]); chunk ranges
     * are cut here from a fresh energy pass. Returns "" when the model
     * isn't there, when memory is too tight to decode safely, or when
     * anything fails; the caller treats that as "send the audio
     * instead", never as a lost turn.
     */
    /**
     * The device's current thermal status (PowerManager's scale, see
     * [ThermalPolicy]), kept current by [SttService]'s thermal
     * listener. Applied as a thread cap when a recogniser is BUILT —
     * a resident one is never rebuilt just to re-thread (the same
     * rule as note-length threading, see [recognizer]).
     */
    @Volatile
    var thermalStatus: Int = ThermalPolicy.STATUS_NONE

    /**
     * [cancelled] is consulted BETWEEN chunks (round-4
     * lightweighting): sherpa-onnx has no mid-decode interrupt, so a
     * cancellation that lands while a long note is decoding can only
     * stop the chunks that haven't started — which is most of the
     * remaining work on a long note, and all of it on the queued
     * ones. A cancelled decode returns "" (its result would be
     * discarded by the caller anyway).
     */
    fun transcribe(context: Context, pcm16le: ByteArray, streaming: Boolean = false, cancelled: () -> Boolean = { false }): String =
        transcribe(context, pcm16le, streaming, null, cancelled)

    /**
     * [transcribe] with the note's per-frame energy map supplied by
     * the caller (round-8 lightweighting, see [AudioPrep]): the
     * main process computed it in the same single pass that
     * trimmed the note, so the chunk splitting below uses it
     * instead of scanning the whole PCM again. Used only when its
     * frame count matches the audio at [VoiceTrim.FRAME_SAMPLES]
     * — anything else is recomputed here, exactly as before.
     */
    fun transcribe(context: Context, pcm16le: ByteArray, streaming: Boolean, frameRms: DoubleArray?, cancelled: () -> Boolean = { false }): String {
        lastDecodeFailure = SttFailure.NONE
        if (!SenseVoiceModel.present(context)) {
            lastDecodeFailure = SttFailure.MODEL_LOAD_FAILED
            return ""
        }
        // Memory gate (see SenseVoiceMemory): only a critically low
        // reading skips the decode now — the old gate (system
        // low-memory flag, or under 256 MB free) fired almost always
        // on a 1 GB device and silently disabled transcription. The
        // recogniser is NOT released here either: this process is
        // sacrificial, and if the system kills it under pressure the
        // note falls back to audio anyway; the trim/idle paths still
        // own the recogniser's release.
        if (memoryCritical(context)) {
            lastDecodeFailure = SttFailure.MEMORY_CRITICAL
            return ""
        }
        useLock.readLock().lock()
        try {
            return transcribeLocked(context, pcm16le, streaming, frameRms, cancelled)
        } finally {
            useLock.readLock().unlock()
        }
    }

    private fun transcribeLocked(context: Context, pcm16le: ByteArray, streaming: Boolean, frameRms: DoubleArray?, cancelled: () -> Boolean): String {
        val seconds = pcm16le.size / 2 / VoiceRecorder.RATE
        // Per-path thread counts (round-7 lightweighting, see
        // SenseVoiceConfig.threadsForPath): a streamed segment is
        // one of many small decodes racing the recording, so it
        // gets the few-thread build; a one-shot note is the only
        // work in flight, so it gets the device's full share (its
        // length sizing from round 2 applies within that path).
        // ThermalPolicy's cap still applies on top, at build time
        // in recognizer().
        val threads = if (streaming) {
            SenseVoiceConfig.threadsForPath(Runtime.getRuntime().availableProcessors(), streaming = true)
        } else {
            SenseVoiceConfig.threadsFor(Runtime.getRuntime().availableProcessors(), seconds)
        }
        val rec = recognizer(context, threads) ?: run {
            // The recogniser could not be built: the client shows
            // the model-load stage instead of the generic line.
            lastDecodeFailure = SttFailure.MODEL_LOAD_FAILED
            return ""
        }
        lastUsedMs = System.currentTimeMillis()
        val totalSamples = pcm16le.size / 2
        // The caller's energy map when it describes this audio
        // (round-8, see AudioPrep); a fresh pass otherwise.
        val frameCount = (totalSamples + VoiceTrim.FRAME_SAMPLES - 1) / VoiceTrim.FRAME_SAMPLES
        val energy = frameRms?.takeIf { it.size == frameCount } ?: VoiceTrim.frameRms(pcm16le)
        // An all-silence STREAMED segment decodes to nothing by
        // construction (round-9 lightweighting, see StreamSilence):
        // skip the recogniser work entirely. The one-shot path is
        // untouched — a whole note still goes through the ordinary
        // flow, whose empty result the caller already handles.
        if (streaming && StreamSilence.allSilent(energy)) return ""
        val ranges = VoiceChunks.splitRanges(totalSamples, energy, VoiceTrim.FRAME_SAMPLES)
        val texts = ArrayList<String>(ranges.size)
        // Decode at audio priority: on the Echo's four A53s an
        // unprioritised decode queues behind everything else the
        // device is doing (restored before returning, whatever happens).
        val oldPriority = Process.getThreadPriority(Process.myTid())
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        try {
            for ((index, range) in ranges.withIndex()) {
                // Between chunks is the only honest cancel point
                // (see transcribe): stop starting further chunks.
                if (index > 0 && cancelled()) return ""
                val (start, end) = range
                val samples = FloatArray(end - start)
                var i = 0
                while (i < samples.size) {
                    val lo = pcm16le[2 * (start + i)].toInt() and 0xFF
                    val hi = pcm16le[2 * (start + i) + 1].toInt()
                    samples[i] = ((hi shl 8) or lo).toShort() / 32768f
                    i++
                }
                val stream = rec.createStream()
                try {
                    stream.acceptWaveform(samples, VoiceRecorder.RATE)
                    rec.decode(stream)
                    texts.add(rec.getResult(stream).text)
                } finally {
                    stream.release()
                }
            }
        } finally {
            Process.setThreadPriority(oldPriority)
        }
        lastUsedMs = System.currentTimeMillis()
        return VoiceChunks.joinTexts(texts)
    }

    /**
     * Build the recogniser ahead of the first note, so the first
     * transcription doesn't pay the model load. A no-op without the
     * model, or when memory is already tight (the first note then
     * simply falls back to audio by the same gate as [transcribe]).
     * Preload has no note to size threads by, so it builds for a long
     * note (the device's full share).
     */
    fun preload(context: Context) {
        if (!SenseVoiceModel.present(context)) return
        if (memoryCritical(context)) return
        val threads = SenseVoiceConfig.threadsFor(Runtime.getRuntime().availableProcessors(), SenseVoiceConfig.LONG_NOTE_SECONDS)
        useLock.readLock().lock()
        try {
            val rec = recognizer(context, threads) ?: return
            lastUsedMs = System.currentTimeMillis()
            warmUp(rec)
        } finally {
            useLock.readLock().unlock()
        }
    }

    /** The build stamp the warm-up decode already ran for (see [warmUp]); null when none. */
    private var warmedStamp: LongArray? = null

    /**
     * One silent decode against the resident recogniser (round-6
     * lightweighting): the first real decode otherwise pays the
     * native side's lazy initialisation — thread pools, allocator
     * arenas, kernel caches — on the user's first note. The buffer
     * is one second of silence and the result is discarded here:
     * it never leaves the engine, let alone reaches a send path.
     * Runs at most once per recogniser build (tracked by the build
     * stamp); a release or a rebuild re-arms it.
     */
    private fun warmUp(rec: OfflineRecognizer) {
        synchronized(lock) {
            val s = stamp ?: return
            if (warmedStamp?.contentEquals(s) == true) return
            warmedStamp = s.copyOf()
        }
        runCatching {
            val stream = rec.createStream()
            try {
                stream.acceptWaveform(FloatArray(VoiceRecorder.RATE), VoiceRecorder.RATE)
                rec.decode(stream)
                rec.getResult(stream)
            } finally {
                stream.release()
            }
        }
    }

    /** Release the resident recogniser (memory pressure / long idle / tight memory). */
    fun release() {
        // The write side waits for any decode still using the
        // recogniser (see useLock), then frees it.
        useLock.writeLock().lock()
        try {
            synchronized(lock) {
                runCatching { recognizer?.release() }
                recognizer = null
                stamp = null
                warmedStamp = null
                lastUsedMs = 0L
            }
        } finally {
            useLock.writeLock().unlock()
        }
    }

    /**
     * Release the recogniser if it has sat unused past the idle bound
     * for the current memory situation (see [SenseVoiceMemory]: the
     * bound is minutes normally, seconds when memory is tight). True
     * when it released. Driven by [SttService]'s ticker.
     */
    fun releaseIfIdle(nowMs: Long, availableBytes: Long = Long.MAX_VALUE): Boolean {
        if (recognizer == null) return false
        if (!SenseVoiceMemory.idleExpired(lastUsedMs, nowMs, availableBytes)) return false
        release()
        return true
    }

    /** [SttService]'s onTrimMemory forwards here; true when the level released the recogniser. */
    fun releaseForTrim(level: Int): Boolean {
        if (!SenseVoiceMemory.shouldReleaseForTrim(level)) return false
        if (recognizer == null) return false
        release()
        return true
    }

    /** True only when available memory is critically low (see [SenseVoiceMemory.CRITICAL_AVAILABLE_BYTES]). */
    private fun memoryCritical(context: Context): Boolean {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return SenseVoiceMemory.shouldFallback(info.availMem, info.lowMemory)
    }

    private fun recognizer(context: Context, threads: Int): OfflineRecognizer? = synchronized(lock) {
        val dir = SenseVoiceModel.dir(context.applicationContext)
        val modelFile = File(dir, SenseVoiceModel.MODEL_FILE)
        val tokensFile = File(dir, SenseVoiceModel.TOKENS_FILE)
        // A hot device decodes with fewer threads (round-4
        // lightweighting, see ThermalPolicy). The cap lands in the
        // build stamp like the requested count; the keep-resident
        // rule below (same files, any thread count) still applies,
        // so the cap takes effect at the next actual build — a
        // release, a file change — not by rebuilding a healthy
        // resident recogniser just to re-thread it.
        val cappedThreads = ThermalPolicy.threadCap(thermalStatus, threads)
        val now = longArrayOf(modelFile.length(), modelFile.lastModified(), tokensFile.length(), cappedThreads.toLong())
        recognizer?.takeIf { stamp?.contentEquals(now) == true }?.let { return it }
        // A resident recogniser built from the same files but threaded
        // for a different note class is kept: re-threading would cost
        // a full model reload, more than the thread count can save on
        // one note (see SenseVoiceConfig.threadsFor).
        recognizer?.takeIf {
            val s = stamp
            s != null && s[0] == now[0] && s[1] == now[1] && s[2] == now[2]
        }?.let { return it }
        // Swap (round-3 audit): the old recogniser is released
        // BEFORE its replacement is built, so the two are never
        // resident at once — a rebuild pays one model's memory,
        // never two. Callers hold useLock's read side, so no decode
        // can be using the old one here either.
        runCatching { recognizer?.release() }
        recognizer = null
        stamp = null
        val config = OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = VoiceRecorder.RATE, featureDim = 80),
            modelConfig = OfflineModelConfig(
                senseVoice = OfflineSenseVoiceModelConfig(
                    model = modelFile.absolutePath,
                    language = "ja",
                    useInverseTextNormalization = true,
                ),
                tokens = tokensFile.absolutePath,
                numThreads = threads,
                provider = "cpu",
            ),
        )
        // Null AssetManager: the model loads from files, not assets.
        runCatching { OfflineRecognizer(null, config) }.getOrNull()?.also {
            recognizer = it
            stamp = now
        }
    }
}
