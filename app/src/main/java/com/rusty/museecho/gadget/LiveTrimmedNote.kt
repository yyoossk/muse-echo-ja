package com.rusty.museecho.gadget

/**
 * Silence trimming done while the note is still being recorded
 * (round-2 lightweighting; the first round measured each buffer's
 * energy during recording and trimmed after the stop — this one drops
 * the silence as it arrives, so the stored note, and with it the
 * post-stop trim work and the buffer itself, stay small).
 *
 * The recorder feeds one read buffer at a time (normally one 50 ms
 * frame) with the buffer's RMS. A frame counts as speech here at
 * [VoiceTrim.SPEECH_RMS_MIN] — the floor [VoiceTrim]'s adaptive
 * threshold never goes below, so this stage only ever drops what the
 * post-stop trim would also drop; it keeps everything else, and
 * [VoiceTrim] still runs on the result before decoding and can only
 * cut further.
 *
 * Shape:
 *  - Before the first speech frame, only the last [padFrames] frames
 *    are held (the pad [VoiceTrim] keeps ahead of speech); older
 *    quiet frames are dropped as they arrive.
 *  - After speech, frames are appended as they come. A run of quiet
 *    frames longer than [longSilenceFrames] is compressed to
 *    [keptSilenceFrames] by truncating the tail as the run grows —
 *    the same first-frames-of-the-run [VoiceTrim] keeps.
 *  - [finish] cuts the trailing quiet run down to [padFrames], the
 *    pad [VoiceTrim] leaves after the last speech.
 *
 * The per-frame RMS list (and each frame's byte length, since a read
 * can return a short buffer) is kept in lockstep with the audio, so
 * the finished pair is exactly what [VoiceTrim.trim]'s
 * precomputed-RMS path expects. Pure and unit-tested; the recorder
 * only supplies frames and takes the finished note out.
 */
class LiveTrimmedNote(
    private val speechRmsMin: Double = VoiceTrim.SPEECH_RMS_MIN,
    private val padFrames: Int = VoiceTrim.PAD_FRAMES,
    private val keptSilenceFrames: Int = VoiceTrim.KEPT_SILENCE_FRAMES,
    private val longSilenceFrames: Int = VoiceTrim.LONG_SILENCE_FRAMES,
) {
    private val pcm = PcmBuffer()
    private val rms = mutableListOf<Double>()
    private val frameLens = mutableListOf<Int>()

    /** Quiet frames held back before the first speech (at most [padFrames]). */
    private val pending = ArrayDeque<ByteArray>()
    private val pendingRms = ArrayDeque<Double>()

    private var seenSpeech = false

    /** Quiet frames currently at the tail of [pcm] (post-speech). */
    private var silenceRun = 0

    /** The current quiet run has already been compressed once: any
     * further quiet frame of the same run is dropped on arrival, so
     * the run's kept length stays [keptSilenceFrames] however long
     * the pause turns out to be (the whole-run shape [VoiceTrim]
     * produces after the fact). */
    private var runCompressed = false

    /** Bytes currently held (stored note plus the pre-speech pad). */
    val sizeBytes: Int get() = pcm.size + pending.sumOf { it.size }

    /** Frames stored so far (note plus the pre-speech pad). */
    val frameCount: Int get() = rms.size + pendingRms.size

    fun writeFrame(frame: ByteArray, length: Int, frameRmsValue: Double) {
        val speech = frameRmsValue >= speechRmsMin
        if (!seenSpeech) {
            if (!speech) {
                pending.addLast(frame.copyOf(length))
                pendingRms.addLast(frameRmsValue)
                while (pending.size > padFrames) {
                    pending.removeFirst()
                    pendingRms.removeFirst()
                }
                return
            }
            seenSpeech = true
            while (pending.isNotEmpty()) {
                val f = pending.removeFirst()
                append(f, f.size, pendingRms.removeFirst())
            }
            append(frame, length, frameRmsValue)
            silenceRun = 0
            runCompressed = false
            return
        }
        append(frame, length, frameRmsValue)
        if (speech) {
            silenceRun = 0
            runCompressed = false
        } else if (runCompressed) {
            // Same run, already compressed: this frame goes straight back out.
            truncateTail(1)
        } else {
            silenceRun++
            if (silenceRun > longSilenceFrames) {
                truncateTail(silenceRun - keptSilenceFrames)
                silenceRun = keptSilenceFrames
                runCompressed = true
            }
        }
    }

    /**
     * The finished note: (PCM bytes, per-frame RMS of those bytes).
     * With no speech at all, this is just the held pad frames — the
     * caller's no-speech gate rejects the note before it is used.
     */
    fun finish(): Pair<ByteArray, DoubleArray> {
        if (!seenSpeech) {
            val out = PcmBuffer()
            val outRms = DoubleArray(pendingRms.size)
            var i = 0
            while (pending.isNotEmpty()) {
                val f = pending.removeFirst()
                out.write(f, 0, f.size)
                outRms[i++] = pendingRms.removeFirst()
            }
            return out.toByteArray() to outRms
        }
        if (silenceRun > padFrames) truncateTail(silenceRun - padFrames)
        return pcm.toByteArray() to rms.toDoubleArray()
    }

    private fun append(frame: ByteArray, length: Int, frameRmsValue: Double) {
        pcm.write(frame, 0, length)
        rms.add(frameRmsValue)
        frameLens.add(length)
    }

    private fun truncateTail(frames: Int) {
        var remaining = frames
        while (remaining > 0 && frameLens.isNotEmpty()) {
            val len = frameLens.removeAt(frameLens.size - 1)
            rms.removeAt(rms.size - 1)
            pcm.truncate(pcm.size - len)
            remaining--
        }
    }
}
