package com.rusty.museecho.gadget

import java.io.ByteArrayOutputStream

/**
 * The pre-transcription audio pipeline as ONE pass (round-8
 * lightweighting).
 *
 * Before this, a one-shot note's PCM was scanned in full more than
 * once on its way to the recogniser: the energy map was computed
 * (by the recorder, or here in the main process) for the silence
 * trim, the trim copied the kept frames out — and then the :stt
 * process scanned the TRIMMED audio in full again to rebuild the
 * very same energy map for its chunk splitting
 * ([VoiceChunks.splitRanges]). [prepare] runs the analysis once:
 * one pass over the samples produces the per-frame energy map;
 * the speech mask (whose peak-relative threshold is the pipeline's
 * gain reference — the peak is tracked from that same map, no
 * separate normalisation scan exists or is needed) and the
 * kept-frame walk are then pure array work, and the trimmed audio
 * and the trimmed audio's OWN energy map come out together. The
 * map rides to :stt with the request (see
 * [SttProtocol.KEY_FRAME_RMS]) so the second full scan is gone.
 *
 * The walk is [VoiceTrim.trim]'s, frame for frame: same mask, same
 * pads, same long-silence compression, so the audio the recogniser
 * hears is byte-identical to what the two-step path produced —
 * the unit tests pin that equivalence against [VoiceTrim.trim]
 * and [VoiceTrim.frameRms]. When nothing is cut, the input array
 * itself is returned (no copy — round-8 in-process copy audit).
 *
 * Pure and unit-tested.
 */
object AudioPrep {

    /** A trimmed note and the per-frame RMS of exactly those bytes. */
    class Prepared(val pcm: ByteArray, val frameRms: DoubleArray)

    fun prepare(
        pcm: ByteArray,
        frameSamples: Int = VoiceTrim.FRAME_SAMPLES,
        precomputedRms: DoubleArray? = null,
        speechFloor: Double = VoiceTrim.SPEECH_RMS_MIN,
    ): Prepared {
        val totalSamples = pcm.size / 2
        if (totalSamples == 0 || frameSamples <= 0) return Prepared(pcm, DoubleArray(0))
        val frameCount = (totalSamples + frameSamples - 1) / frameSamples
        val rms = precomputedRms?.takeIf { it.size == frameCount } ?: VoiceTrim.frameRms(pcm, frameSamples)
        if (rms.isEmpty()) return Prepared(pcm, rms)
        val speech = VoiceTrim.speechMask(rms, speechFloor)
        val first = speech.indexOfFirst { it }
        // No speech anywhere: trim returns the note untouched, and
        // the energy map of the untouched note is the map itself.
        if (first < 0) return Prepared(pcm, rms)
        val last = speech.indexOfLast { it }
        val from = maxOf(0, first - VoiceTrim.PAD_FRAMES)
        val to = minOf(rms.size, last + 1 + VoiceTrim.PAD_FRAMES)
        // The kept frames, in order — VoiceTrim.trim's walk,
        // verbatim, recording indices instead of writing bytes.
        val kept = ArrayList<Int>()
        var f = from
        while (f < to) {
            if (speech[f]) {
                kept.add(f)
                f++
            } else {
                var runEnd = f
                while (runEnd < to && !speech[runEnd]) runEnd++
                val run = runEnd - f
                val keep = if (run > VoiceTrim.LONG_SILENCE_FRAMES) VoiceTrim.KEPT_SILENCE_FRAMES else run
                for (k in 0 until keep) kept.add(f + k)
                f = runEnd
            }
        }
        // Nothing was cut (no head/tail trim, no compressed run):
        // the input IS the output — hand it back without a copy.
        if (from == 0 && to == rms.size && kept.size == rms.size) return Prepared(pcm, rms)
        val out = ByteArrayOutputStream()
        val outRms = DoubleArray(kept.size)
        for ((i, frame) in kept.withIndex()) {
            writeFrame(out, pcm, frame, frameSamples, totalSamples)
            outRms[i] = rms[frame]
        }
        return Prepared(out.toByteArray(), outRms)
    }

    /** [VoiceTrim]'s frame writer, same bounds (the last frame may be short). */
    private fun writeFrame(out: ByteArrayOutputStream, pcm: ByteArray, frame: Int, frameSamples: Int, totalSamples: Int) {
        val startByte = frame * frameSamples * 2
        val endByte = minOf(startByte + frameSamples * 2, totalSamples * 2)
        if (startByte < endByte) out.write(pcm, startByte, endByte - startByte)
    }
}
