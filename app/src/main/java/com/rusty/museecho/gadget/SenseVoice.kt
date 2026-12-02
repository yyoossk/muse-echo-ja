package com.rusty.museecho.gadget

import android.app.ActivityManager
import android.content.Context
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import java.io.File

/** Recogniser tuning for [SenseVoice], kept free of sherpa types so it stays unit-testable. */
object SenseVoiceConfig {
    const val MIN_THREADS = 2
    const val MAX_THREADS = 4

    /** Decode threads for a device with [cores] cores: use them, but never starve the rest of the app. */
    fun threadsFor(cores: Int): Int = cores.coerceIn(MIN_THREADS, MAX_THREADS)
}

/**
 * On-device transcription of a voice note with SenseVoice (via
 * sherpa-onnx), Japanese fixed, inverse text normalisation on. This is
 * what lets a voice turn be sent to Muse as Japanese text instead of
 * audio: the server-side transcription hears the user's Japanese as
 * English, the on-device model's text never goes through it.
 *
 * Speed shape (the "heavy/slow" fixes):
 *  - The recogniser is preloaded once the service is up ([preload])
 *    and kept resident, so a note doesn't pay the 239 MB model load;
 *    it is released again under system memory pressure
 *    ([releaseForTrim] via GadgetService.onTrimMemory), after a long
 *    idle ([releaseIfIdle], driven by the service watchdog), or when
 *    memory is too tight to decode safely ([SenseVoiceMemory]).
 *  - Only the speech in a note is decoded: [VoiceTrim] cuts the
 *    leading/trailing silence and compresses long pauses first, and
 *    [VoiceChunks] decodes a long note in bounded chunks cut at
 *    silence, sequentially on the one recogniser (a second instance
 *    would double the model's memory).
 *  - Decode threads follow the device's core count
 *    ([SenseVoiceConfig.threadsFor]).
 *
 * It is entirely separate from the Vosk wake-word listener: this class
 * owns its recogniser and the SenseVoice model files, Vosk owns its
 * model and recognisers, and neither touches the other's files or
 * native handles.
 *
 * Call [transcribe] / [preload] on a background thread: loading the
 * model and decoding both take real time.
 */
object SenseVoice {
    private val lock = Any()
    private var recognizer: OfflineRecognizer? = null

    /** (model length, model mtime, tokens length) of the files [recognizer] was built from. */
    private var stamp: LongArray? = null

    /** When the recogniser last finished (or started) real work; 0 = not resident / never used. */
    @Volatile
    private var lastUsedMs = 0L

    /**
     * Transcribe 16 kHz mono PCM16 (little-endian, the [VoiceRecorder]
     * format without its WAV header) into Japanese text. Returns ""
     * when the model isn't there, when memory is too tight to decode
     * safely, or when anything fails; the caller treats that as "send
     * the audio instead", never as a lost turn. [frameRms] is the
     * recorder's per-buffer energy map of this very note, when it has
     * one: it spares [VoiceTrim] a second analysis pass over the audio.
     */
    fun transcribe(context: Context, pcm16le: ByteArray, frameRms: DoubleArray? = null): String {
        if (!SenseVoiceModel.present(context)) return ""
        // Memory gate: with little memory free, holding or loading the
        // model risks the whole process; free it and let the note go
        // as audio instead.
        if (memoryLow(context)) {
            release()
            return ""
        }
        val rec = recognizer(context) ?: return ""
        lastUsedMs = System.currentTimeMillis()
        val trimmed = VoiceTrim.trim(pcm16le, precomputedRms = frameRms)
        val chunks = VoiceChunks.split(trimmed)
        val texts = ArrayList<String>(chunks.size)
        for (chunk in chunks) {
            val samples = FloatArray(chunk.size / 2)
            var i = 0
            while (i < samples.size) {
                val lo = chunk[2 * i].toInt() and 0xFF
                val hi = chunk[2 * i + 1].toInt()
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
        lastUsedMs = System.currentTimeMillis()
        return VoiceChunks.joinTexts(texts)
    }

    /**
     * Build the recogniser ahead of the first note, so the first
     * transcription doesn't pay the model load. A no-op without the
     * model, or when memory is already tight (the first note then
     * simply falls back to audio by the same gate as [transcribe]).
     */
    fun preload(context: Context) {
        if (!SenseVoiceModel.present(context)) return
        if (memoryLow(context)) return
        if (recognizer(context) != null) lastUsedMs = System.currentTimeMillis()
    }

    /** Release the resident recogniser (memory pressure / long idle / tight memory). */
    fun release() {
        synchronized(lock) {
            runCatching { recognizer?.release() }
            recognizer = null
            stamp = null
            lastUsedMs = 0L
        }
    }

    /** Release the recogniser if it has sat unused past the idle bound; true when it did. */
    fun releaseIfIdle(nowMs: Long): Boolean {
        if (recognizer == null) return false
        if (!SenseVoiceMemory.idleExpired(lastUsedMs, nowMs)) return false
        release()
        return true
    }

    /** GadgetService's onTrimMemory forwards here; true when the level released the recogniser. */
    fun releaseForTrim(level: Int): Boolean {
        if (!SenseVoiceMemory.shouldReleaseForTrim(level)) return false
        if (recognizer == null) return false
        release()
        return true
    }

    private fun memoryLow(context: Context): Boolean {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return SenseVoiceMemory.shouldFallback(info.availMem, info.lowMemory)
    }

    private fun recognizer(context: Context): OfflineRecognizer? = synchronized(lock) {
        val dir = SenseVoiceModel.dir(context.applicationContext)
        val modelFile = File(dir, SenseVoiceModel.MODEL_FILE)
        val tokensFile = File(dir, SenseVoiceModel.TOKENS_FILE)
        val now = longArrayOf(modelFile.length(), modelFile.lastModified(), tokensFile.length())
        recognizer?.takeIf { stamp?.contentEquals(now) == true }?.let { return it }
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
                numThreads = SenseVoiceConfig.threadsFor(Runtime.getRuntime().availableProcessors()),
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
