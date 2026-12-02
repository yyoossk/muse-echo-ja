package com.rusty.museecho.gadget

import java.io.ByteArrayOutputStream

/**
 * Silence trimming for on-device transcription (SenseVoice speed fix:
 * recognise speech, not the room around it). The recogniser is fed only
 * the parts of a voice note that carry speech: the quiet before the
 * user starts talking and after they finish is cut away, and a long
 * pause in the middle is compressed to a short one. Shorter audio is
 * proportionally faster to decode, and SenseVoice's accuracy does not
 * depend on the silences.
 *
 * Pure and unit-tested: the analysis runs over per-frame RMS values,
 * which the caller may supply precomputed ([VoiceRecorder] measures
 * exactly this while recording, so the post-stop pass costs nothing —
 * see [transcribe]'s caller in GadgetService). The audio that falls
 * back to the server when transcription fails is never trimmed: this
 * only shapes what the on-device recogniser hears.
 */
object VoiceTrim {
    /** Samples per analysis frame: 50 ms at 16 kHz — the [VoiceRecorder] read buffer. */
    const val FRAME_SAMPLES = VoiceRecorder.RATE / 20

    /** A frame quieter than this RMS is never speech (same floor as the recorder's). */
    const val SPEECH_RMS_MIN = 120.0

    /** Speech must also reach this share of the note's peak, so a loud room doesn't make everything "speech". */
    const val PEAK_RATIO = 0.08

    /** Frames of quiet kept around speech, so word edges are not clipped (2 × 50 ms). */
    const val PAD_FRAMES = 2

    /** An internal quiet run longer than this (16 × 50 ms = 800 ms) is compressed… */
    const val LONG_SILENCE_FRAMES = 16

    /** …down to this many frames (6 × 50 ms = 300 ms). */
    const val KEPT_SILENCE_FRAMES = 6

    /** Per-frame RMS of 16 kHz mono PCM16 (little-endian). The last frame may be short. */
    fun frameRms(pcm: ByteArray, frameSamples: Int = FRAME_SAMPLES): DoubleArray {
        val totalSamples = pcm.size / 2
        if (totalSamples == 0 || frameSamples <= 0) return DoubleArray(0)
        val frames = (totalSamples + frameSamples - 1) / frameSamples
        val out = DoubleArray(frames)
        for (f in 0 until frames) {
            val start = f * frameSamples
            val end = minOf(start + frameSamples, totalSamples)
            var sum = 0.0
            for (i in start until end) {
                val lo = pcm[2 * i].toInt() and 0xFF
                val hi = pcm[2 * i + 1].toInt()
                val s = ((hi shl 8) or lo).toShort().toDouble()
                sum += s * s
            }
            out[f] = kotlin.math.sqrt(sum / (end - start))
        }
        return out
    }

    /** Which frames carry speech, by the adaptive threshold (see [SPEECH_RMS_MIN] / [PEAK_RATIO]). */
    fun speechMask(rms: DoubleArray): BooleanArray = speechMask(rms, SPEECH_RMS_MIN)

    /**
     * Which frames carry speech, with the fixed part of the threshold
     * replaced by [speechFloor] — the room-calibrated floor from
     * [NoiseCalibrator] (round-3 lightweighting). The peak-relative
     * part is unchanged, and a [speechFloor] at the default
     * reproduces [speechMask] exactly.
     */
    fun speechMask(rms: DoubleArray, speechFloor: Double): BooleanArray {
        val peak = rms.maxOrNull() ?: 0.0
        val threshold = maxOf(speechFloor, peak * PEAK_RATIO)
        return BooleanArray(rms.size) { rms[it] >= threshold }
    }

    /**
     * The note with leading/trailing silence cut and long internal
     * silences compressed. Returns [pcm] itself when nothing looks like
     * speech (the recogniser — and, on failure, the audio fallback —
     * then see exactly what they saw before this fix existed).
     * [precomputedRms] is used only when its frame count matches [pcm]
     * at [frameSamples]; anything else is recomputed here.
     */
    fun trim(pcm: ByteArray, frameSamples: Int = FRAME_SAMPLES, precomputedRms: DoubleArray? = null): ByteArray =
        trim(pcm, frameSamples, precomputedRms, SPEECH_RMS_MIN)

    /**
     * [trim] with a room-calibrated speech floor (see
     * [NoiseCalibrator]): in a quiet room the floor drops below
     * [SPEECH_RMS_MIN] and more of the room tone around the words is
     * cut before decoding. The default floor reproduces [trim].
     */
    fun trim(pcm: ByteArray, frameSamples: Int, precomputedRms: DoubleArray?, speechFloor: Double): ByteArray {
        val totalSamples = pcm.size / 2
        if (totalSamples == 0 || frameSamples <= 0) return pcm
        val frameCount = (totalSamples + frameSamples - 1) / frameSamples
        val rms = precomputedRms?.takeIf { it.size == frameCount } ?: frameRms(pcm, frameSamples)
        if (rms.isEmpty()) return pcm
        val speech = speechMask(rms, speechFloor)
        val first = speech.indexOfFirst { it }
        if (first < 0) return pcm
        val last = speech.indexOfLast { it }
        val from = maxOf(0, first - PAD_FRAMES)
        val to = minOf(rms.size, last + 1 + PAD_FRAMES)
        val out = ByteArrayOutputStream()
        var f = from
        while (f < to) {
            if (speech[f]) {
                writeFrame(out, pcm, f, frameSamples, totalSamples)
                f++
            } else {
                var runEnd = f
                while (runEnd < to && !speech[runEnd]) runEnd++
                val run = runEnd - f
                val keep = if (run > LONG_SILENCE_FRAMES) KEPT_SILENCE_FRAMES else run
                for (k in 0 until keep) writeFrame(out, pcm, f + k, frameSamples, totalSamples)
                f = runEnd
            }
        }
        return out.toByteArray()
    }

    private fun writeFrame(out: ByteArrayOutputStream, pcm: ByteArray, frame: Int, frameSamples: Int, totalSamples: Int) {
        val startByte = frame * frameSamples * 2
        val endByte = minOf(startByte + frameSamples * 2, totalSamples * 2)
        if (startByte < endByte) out.write(pcm, startByte, endByte - startByte)
    }
}
