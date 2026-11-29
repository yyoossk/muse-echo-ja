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
    private val log: (String) -> Unit = { GadgetState.log(it) },
) {
    @Volatile private var tts: OfflineTts? = null
    @Volatile private var loadedDir: File? = null

    /** Set when a load attempt failed; cleared by [refresh] or a good load. */
    @Volatile private var failed = false

    @Volatile private var stopRequested = false
    private val runId = AtomicLong(0)
    private val speakLock = Any()

    @Volatile private var peak = 0f
    @Volatile private var lastActiveMs = 0L

    /** True when the selected voice's pack is on disk and loading hasn't failed. */
    val ready: Boolean get() = installed() && !failed

    fun installed(): Boolean {
        val d = modelDir()
        return File(d, "model.onnx").isFile && File(d, "lexicon.txt").isFile && File(d, "tokens.txt").isFile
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

    /**
     * Speak on the calling thread (use a worker). Streams: the engine is
     * asked for one sentence at a time and samples are written to the track
     * as they arrive, so playback starts with the first sentence while the
     * rest still generate. [onStart] fires when audio actually begins.
     */
    fun speakBlocking(text: String, onStart: () -> Unit = {}) {
        val engine = engine() ?: return
        val id = runId.incrementAndGet()
        stopRequested = false
        val parts = splitSentences(text)
        if (parts.isEmpty()) return
        synchronized(speakLock) {
            if (runId.get() != id) return
            var track: android.media.AudioTrack? = null
            var started = false
            var lastEnd = 0f
            try {
                for (part in parts) {
                    if (stopRequested || runId.get() != id) break
                    val sink = SampleSink()
                    val speed = speechRate().coerceIn(0.5f, 2f)
                    val audio = engine.generateWithCallback(part, 0, speed, sink.callback)
                    if (sink.error != null) {
                        log("内蔵の読み上げに失敗しました： ${sink.error}")
                        break
                    }
                    if (stopRequested || runId.get() != id) break
                    val chunks = sink.chunks
                    if (chunks.isEmpty()) continue
                    if (track == null) {
                        track = newTrack(audio.sampleRate)
                        track.play()
                    }
                    // Crossfade chunk edges: the model clicks there otherwise.
                    val fade = (audio.sampleRate / 200).coerceAtLeast(1) // 5 ms
                    var prevTail = FloatArray(0)
                    for (chunk in chunks) {
                        if (stopRequested || runId.get() != id) break
                        val out = FloatArray(chunk.size)
                        System.arraycopy(chunk, 0, out, 0, chunk.size)
                        if (prevTail.isNotEmpty()) {
                            val m = minOf(fade, prevTail.size, out.size)
                            for (i in 0 until m) {
                                val t = (i + 1f) / (m + 1f)
                                out[i] = prevTail[i] * (1f - t) + out[i] * t
                            }
                        }
                        writeAll(track, out)
                        val p = out.maxOfOrNull { abs(it) } ?: 0f
                        if (p > peak) peak = p
                        lastActiveMs = System.currentTimeMillis()
                        if (!started) {
                            started = true
                            onStart()
                        }
                        prevTail = if (out.size > fade) out.copyOfRange(out.size - fade, out.size) else out
                    }
                    lastEnd = chunks.lastOrNull()?.lastOrNull() ?: 0f
                }
                // Let the tail drain before the track goes away.
                if (track != null && !stopRequested && runId.get() == id) Thread.sleep(350)
            } catch (t: Throwable) {
                log("内蔵の読み上げに失敗しました： ${t.message ?: t.javaClass.simpleName}")
            } finally {
                runCatching { track?.stop() }
                runCatching { track?.release() }
                peak = 0f
            }
        }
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
