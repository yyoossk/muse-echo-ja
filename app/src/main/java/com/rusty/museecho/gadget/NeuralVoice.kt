package com.rusty.museecho.gadget

import com.k2fsa.sherpa.onnx.GeneratedAudio
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import kotlin.math.abs

/**
 * The built-in neural voice (MeloTTS Japanese via sherpa-onnx), for devices
 * whose system TTS has no Japanese voice at all — e.g. a LineageOS Echo
 * Show. The model pack is downloaded on demand (see [TtsModel]); nothing
 * neural is bundled in the APK beyond the sherpa-onnx runtime itself.
 *
 * Restored 2026-11-29 from the integration removed in the 20261129-1606
 * round (it drove an English Piper voice then), re-pointed at MeloTTS:
 * model.onnx + lexicon.txt (words → phonemes + tones) + tokens.txt, no
 * espeak data dir. Synthesis streams sentence by sentence into an
 * AudioTrack so the first words play while the rest generate.
 */
class NeuralVoice(
    private val modelDir: () -> File,
    private val speechRate: () -> Float,
    /** The user's reading dictionary, applied to the text before synthesis. */
    private val dictionary: () -> List<ReadingDictionary.Entry> = { emptyList() },
    /** Playback gain for the Setup volume boost (1.0 = off). */
    private val gain: () -> Float = { 1.0f },
    /** Breathing room between sentences, in ms (0 = none). */
    private val sentencePauseMs: () -> Int = { 0 },
    /** Level each sentence toward the running average (see [LoudnessNorm]). */
    private val normalize: () -> Boolean = { false },
    /** Lift the consonant band a little (see [ClarityFilter]). */
    private val clarity: () -> Boolean = { false },
    /** Speed-first synthesis for slow devices (see [BuiltinFastMode]). */
    private val fastMode: () -> Boolean = { false },
    /** Fires true while the model loads, false when it is done (or failed). */
    private val onLoadingChanged: (Boolean) -> Unit = {},
    private val log: (String) -> Unit = { GadgetState.log(it) },
) {
    @Volatile private var tts: OfflineTts? = null
    @Volatile private var loadedDir: File? = null

    /** Set when a load attempt failed; cleared by [refresh] or a good load. */
    @Volatile private var failed = false

    @Volatile private var stopRequested = false

    /** Skip just the sentence playing now (see [skipSentence]). */
    @Volatile private var skipSentence = false
    private val runId = AtomicLong(0)
    private val speakLock = Any()

    @Volatile private var peak = 0f
    @Volatile private var lastActiveMs = 0L

    /** The running loudness target for [LoudnessNorm]; only touched under speakLock. */
    private var normTarget = 0.0

    /** True when the selected voice's pack is on disk and loading hasn't failed. */
    val ready: Boolean get() = installed() && !failed

    fun installed(): Boolean {
        val d = modelDir()
        return File(d, "model.onnx").isFile && File(d, "lexicon.txt").isFile && File(d, "tokens.txt").isFile
    }

    /**
     * Load the engine ahead of time (Setup's preload option), so the first
     * reply doesn't pay the model-load cost. No-op without a pack on disk;
     * a failed load is remembered by [engine] and reported when speech is
     * actually attempted, not here.
     */
    fun preloadAsync() {
        if (!installed()) return
        thread(name = "neural-preload", isDaemon = true) { runCatching { engine() } }
    }

    /** After a (re)download: drop the loaded engine so the next speak reloads. */
    fun refresh() {
        synchronized(speakLock) {
            tts?.release()
            tts = null
            loadedDir = null
            failed = false
        }
    }

    private fun engine(): OfflineTts? {
        tts?.let { if (loadedDir == modelDir()) return it }
        if (failed && loadedDir == modelDir()) return null
        val dir = modelDir()
        val model = File(dir, "model.onnx")
        val lexicon = File(dir, "lexicon.txt")
        val tokens = File(dir, "tokens.txt")
        if (!model.isFile || !lexicon.isFile || !tokens.isFile) return null
        // The load takes seconds on a slow device; say so on screen (the
        // service wires this to GadgetState.builtinPreparing), so the wait
        // for the first reply doesn't look like a hang.
        onLoadingChanged(true)
        try {
            return loadEngine(dir, model, lexicon, tokens)
        } finally {
            onLoadingChanged(false)
        }
    }

    private fun loadEngine(dir: File, model: File, lexicon: File, tokens: File): OfflineTts? {
        return try {
            val started = System.currentTimeMillis()
            val engine = OfflineTts(
                config = OfflineTtsConfig(
                    model = OfflineTtsModelConfig(
                        vits = OfflineTtsVitsModelConfig(
                            model = model.absolutePath,
                            lexicon = lexicon.absolutePath,
                            tokens = tokens.absolutePath,
                        ),
                        numThreads = 4,
                        debug = false,
                        provider = "cpu",
                    ),
                ),
            )
            synchronized(speakLock) {
                tts?.release()
                tts = engine
                loadedDir = dir
                failed = false
            }
            log("内蔵の読み上げエンジンを読み込みました（${System.currentTimeMillis() - started}ms）")
            engine
        } catch (t: Throwable) {
            failed = true
            loadedDir = dir
            log("内蔵の読み上げエンジンの読み込みに失敗しました： ${t.message ?: t.javaClass.simpleName}")
            null
        }
    }

    /** Synthesis results, reused across utterances (see [SynthCache]). */
    private val cache = SynthCache()

    /** One sentence's audio, from the cache or freshly generated. */
    private fun synthesize(engine: OfflineTts, part: String, speed: Float): SynthCache.Entry? {
        cache.get(part, speed)?.let { return it }
        val sink = SampleSink()
        val audio = engine.generateWithCallback(part, 0, speed, sink.callback)
        if (sink.error != null) {
            log("内蔵の読み上げに失敗しました： ${sink.error}")
            return null
        }
        val entry = SynthCache.Entry(sink.chunks, audio.sampleRate)
        if (entry.chunks.isNotEmpty()) cache.put(part, speed, entry)
        return entry
    }

    /**
     * Speak on the calling thread (use a worker). The next sentence is
     * synthesized on a side thread while the current one plays, so the
     * gap between sentences is just the playback hand-off; sentences
     * already in the [SynthCache] skip generation altogether. [onStart]
     * fires when audio actually begins.
     */
    fun speakBlocking(text: String, onStart: () -> Unit = {}, onProgress: (Int, Int) -> Unit = { _, _ -> }) {
        val engine = engine() ?: return
        val id = runId.incrementAndGet()
        stopRequested = false
        skipSentence = false
        // The reading dictionary rewrites how things are read, never what
        // the captions show (callers keep the original text for those).
        val parts = splitSentences(ReadingDictionary.apply(text, dictionary()))
        if (parts.isEmpty()) return
        synchronized(speakLock) {
            if (runId.get() != id) return
            var track: android.media.AudioTrack? = null
            var started = false
            val speed = BuiltinFastMode.synthSpeed(speechRate(), fastMode())
            val pool = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
                Thread(r, "neural-presynth").apply { isDaemon = true }
            }
            try {
                var future = pool.submit(java.util.concurrent.Callable { synthesize(engine, parts[0], speed) })
                for (i in parts.indices) {
                    if (stopRequested || runId.get() != id) break
                    skipSentence = false
                    val entry = runCatching { future.get() }.getOrNull() ?: break
                    // Start the next sentence generating before this one plays.
                    future = if (i + 1 < parts.size) {
                        pool.submit(java.util.concurrent.Callable { synthesize(engine, parts[i + 1], speed) })
                    } else {
                        pool.submit(java.util.concurrent.Callable<SynthCache.Entry?> { null })
                    }
                    if (stopRequested || runId.get() != id) break
                    val chunks = entry.chunks
                    if (chunks.isEmpty()) continue
                    onProgress(i + 1, parts.size)
                    if (track == null) {
                        track = newTrack(entry.sampleRate)
                        track.play()
                    }
                    // Loudness normalisation: pull this sentence toward
                    // the running level of the ones before it, so the
                    // volume doesn't jump between sentences. The gain is
                    // applied at playback (like the boost), so the
                    // synthesis cache stays level-agnostic.
                    val normGain = if (normalize()) {
                        val r = LoudnessNorm.rms(chunks)
                        val g = LoudnessNorm.gainFor(r, normTarget)
                        normTarget = LoudnessNorm.nextTarget(normTarget, r)
                        g
                    } else {
                        1.0f
                    }
                    val clarityFilter = if (clarity()) ClarityFilter() else null
                    // Crossfade chunk edges: the model clicks there otherwise.
                    val fade = (entry.sampleRate / 200).coerceAtLeast(1) // 5 ms
                    var prevTail = FloatArray(0)
                    for (chunk in chunks) {
                        if (stopRequested || skipSentence || runId.get() != id) break
                        val out = FloatArray(chunk.size)
                        System.arraycopy(chunk, 0, out, 0, chunk.size)
                        if (prevTail.isNotEmpty()) {
                            val m = minOf(fade, prevTail.size, out.size)
                            for (j in 0 until m) {
                                val t = (j + 1f) / (m + 1f)
                                out[j] = prevTail[j] * (1f - t) + out[j] * t
                            }
                        }
                        val clarified = clarityFilter?.process(out) ?: out
                        val gained = applyGain(clarified, (gain() * normGain).coerceIn(0.3f, 3f))
                        writeAll(track, gained)
                        val p = gained.maxOfOrNull { abs(it) } ?: 0f
                        if (p > peak) peak = p
                        lastActiveMs = System.currentTimeMillis()
                        if (!started) {
                            started = true
                            onStart()
                        }
                        prevTail = if (gained.size > fade) gained.copyOfRange(gained.size - fade, gained.size) else gained
                    }
                    if (skipSentence) {
                        // Cut this sentence off: drop the track (and its
                        // buffered tail with it) and move straight on; the
                        // next sentence opens a fresh one.
                        track?.let { runCatching { it.stop() }; runCatching { it.release() } }
                        track = null
                        skipSentence = false
                        continue
                    }
                    // The user's pause between sentences: silence on the
                    // same track, so it costs no playback hand-off.
                    if (i + 1 < parts.size && !stopRequested && runId.get() == id) {
                        val pause = SentencePause.clampMs(sentencePauseMs())
                        val t = track
                        if (pause > 0 && t != null) {
                            writeAll(t, FloatArray(SentencePause.silenceSamples(entry.sampleRate, pause)))
                        }
                    }
                }
                // Let the tail drain before the track goes away.
                if (track != null && !stopRequested && runId.get() == id) Thread.sleep(350)
            } catch (t: Throwable) {
                log("内蔵の読み上げに失敗しました： ${t.message ?: t.javaClass.simpleName}")
            } finally {
                pool.shutdownNow()
                runCatching { track?.stop() }
                runCatching { track?.release() }
                peak = 0f
            }
        }
    }

    /**
     * The weekly self-test's synthesis (see [VoiceSelfTest]): generate
     * the fixed test sentence without playing anything, and judge the
     * samples. Call on a worker thread. False when the engine won't load
     * or the audio isn't speech-shaped.
     */
    fun selfTest(): Boolean {
        val engine = engine() ?: return false
        val sink = SampleSink()
        val audio = runCatching {
            engine.generateWithCallback(VoiceSelfTest.TEST_SENTENCE, 0, 1.0f, sink.callback)
        }.getOrNull() ?: return false
        if (sink.error != null) return false
        val all = FloatArray(sink.chunks.sumOf { it.size })
        var off = 0
        for (chunk in sink.chunks) {
            chunk.copyInto(all, off)
            off += chunk.size
        }
        return VoiceSelfTest.healthy(all, audio.sampleRate)
    }

    /** Receives generated chunks. A real class implementing the function
     * type: sherpa's native side looks the invoke method up on the object's
     * class, and a bare lambda's synthetic class defeats that lookup (the
     * process dies with UnsatisfiedLinkError — hard-won lesson). */
    private class SampleSink {
        val chunks = mutableListOf<FloatArray>()
        @Volatile var error: String? = null
        val callback: (FloatArray) -> Int = object : Function1<FloatArray, Int> {
            override fun invoke(samples: FloatArray): Int {
                if (samples.isNotEmpty()) chunks.add(samples.copyOf())
                return 1
            }
        }
    }

    private fun newTrack(sampleRate: Int): android.media.AudioTrack {
        val min = android.media.AudioTrack.getMinBufferSize(
            sampleRate,
            android.media.AudioFormat.CHANNEL_OUT_MONO,
            android.media.AudioFormat.ENCODING_PCM_FLOAT,
        )
        return android.media.AudioTrack.Builder()
            .setAudioAttributes(
                android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                android.media.AudioFormat.Builder()
                    .setEncoding(android.media.AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(maxOf(min, sampleRate * 2))
            .setTransferMode(android.media.AudioTrack.MODE_STREAM)
            .build()
    }

    private fun writeAll(track: android.media.AudioTrack, samples: FloatArray) {
        var off = 0
        while (off < samples.size) {
            if (stopRequested) return
            val n = track.write(samples, off, samples.size - off, android.media.AudioTrack.WRITE_BLOCKING)
            if (n <= 0) return
            off += n
        }
    }

    fun stop() {
        stopRequested = true
        runId.incrementAndGet()
    }

    /** Drop the sentence playing now and carry on with the next one. */
    fun skipSentence() {
        skipSentence = true
    }

    /** Recent output loudness 0..1 for the blob's speaking animation; -1 idle. */
    fun outputLevel(): Float {
        if (System.currentTimeMillis() - lastActiveMs > 250) return -1f
        val p = peak
        peak *= 0.6f
        return p.coerceIn(0f, 1f)
    }

    fun release() {
        stop()
        synchronized(speakLock) {
            tts?.release()
            tts = null
            loadedDir = null
        }
    }

    companion object {
        /**
         * The Setup volume boost: scale [samples] by [gain], hard-clipped
         * to the valid range so loud peaks distort instead of wrapping.
         * A gain of exactly 1 returns the input unchanged.
         */
        fun applyGain(samples: FloatArray, gain: Float): FloatArray {
            if (gain == 1.0f) return samples
            val out = FloatArray(samples.size)
            for (i in samples.indices) out[i] = (samples[i] * gain).coerceIn(-1f, 1f)
            return out
        }

        /** Split into speakable chunks at Japanese sentence punctuation. */
        fun splitSentences(text: String): List<String> =
            firstChunks(text)

        internal fun firstChunks(text: String): List<String> {
            val out = mutableListOf<String>()
            val sb = StringBuilder()
            for (ch in text) {
                sb.append(ch)
                if (ch == '。' || ch == '！' || ch == '？' || ch == '\n') {
                    val s = sb.toString().trim()
                    if (s.isNotEmpty()) out.add(s)
                    sb.clear()
                }
            }
            val tail = sb.toString().trim()
            if (tail.isNotEmpty()) out.add(tail)
            return out
        }
    }
}
