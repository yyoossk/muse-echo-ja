package com.rusty.museecho.gadget

import android.content.Context
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import java.io.File

/**
 * On-device transcription of a voice note with SenseVoice (via
 * sherpa-onnx), Japanese fixed, inverse text normalisation on. This is
 * what lets a voice turn be sent to Muse as Japanese text instead of
 * audio: the server-side transcription hears the user's Japanese as
 * English, the on-device model's text never goes through it.
 *
 * The recogniser is built once and kept — loading a 239 MB model for
 * every note would dwarf the transcription itself — and rebuilt when
 * the model files on disk change (a re-download), which the stamp
 * check catches. It is entirely separate from the Vosk wake-word
 * listener: this class owns its recogniser and the SenseVoice model
 * files, Vosk owns its model and recognisers, and neither touches the
 * other's files or native handles, so transcription can run while the
 * wake listener is listening (or paused, or restarting) without any
 * shared-state hazard.
 *
 * Call [transcribe] on a background thread: the first call loads the
 * model, and even a warm decode of a long note takes real time.
 */
object SenseVoice {
    private val lock = Any()
    private var recognizer: OfflineRecognizer? = null

    /** (model length, model mtime, tokens length) of the files [recognizer] was built from. */
    private var stamp: LongArray? = null

    /**
     * Transcribe 16 kHz mono PCM16 (little-endian, the [VoiceRecorder]
     * format without its WAV header) into Japanese text. Returns ""
     * when the model isn't there or anything fails; the caller treats
     * that as "send the audio instead", never as a lost turn.
     */
    fun transcribe(context: Context, pcm16le: ByteArray): String {
        if (!SenseVoiceModel.present(context)) return ""
        val rec = recognizer(context) ?: return ""
        val samples = FloatArray(pcm16le.size / 2)
        var i = 0
        while (i < samples.size) {
            val lo = pcm16le[2 * i].toInt() and 0xFF
            val hi = pcm16le[2 * i + 1].toInt()
            samples[i] = ((hi shl 8) or lo).toShort() / 32768f
            i++
        }
        val stream = rec.createStream()
        try {
            stream.acceptWaveform(samples, VoiceRecorder.RATE)
            rec.decode(stream)
            return rec.getResult(stream).text.trim()
        } finally {
            stream.release()
        }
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
                numThreads = 2,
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
