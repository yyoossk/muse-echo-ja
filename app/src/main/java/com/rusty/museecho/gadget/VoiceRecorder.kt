package com.rusty.museecho.gadget

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread

/**
 * Records a voice note: 16 kHz mono 16-bit PCM, wrapped as WAV, the same
 * format the ESP32 boards upload. Capped at [MAX_SECONDS].
 *
 * [onLevel] hears every buffer's level (0..1) as it is read, for the
 * home screen's mic waveform; it adds no capture of its own.
 *
 * Round-2 lightweighting shape: the read buffers, the RMS array and
 * the note's byte store are all fields reused across notes (see
 * [PcmBuffer]) instead of per-note allocations, and the finished note
 * leaves through [stopPcm] as raw PCM — the WAV header is only built
 * when the note is actually sent as audio, so the transcription path
 * no longer pays for the wrap (and the copies it took) just to strip
 * it again. With [start]'s trimLive the silence is dropped as it is
 * recorded (see [LiveTrimmedNote]) and the stored note is the trimmed
 * one; without it the note is stored whole, exactly as before.
 */
class VoiceRecorder(
    private val onLevel: (Float) -> Unit = {},
    /** The audio source that delivered real input last time on this device (see [MicInput]); tried first. */
    private val preferredSource: () -> Int? = { null },
    /** A source delivered real (non-zero) input: remember it as the preferred one. */
    private val onWorkingSource: (Int) -> Unit = {},
    private val log: (String) -> Unit = {},
) {
    @Volatile
    private var recording = false
    private var worker: Thread? = null

    /** The note's bytes, kept across notes (its capacity is the largest note so far). */
    private val pcm = PcmBuffer()

    /** Read buffers, allocated once and reused by every note's worker. */
    private val readBuf = ShortArray(RATE / 20)
    private val readBytes = ByteBuffer.allocate(RATE / 20 * 2).order(ByteOrder.LITTLE_ENDIAN)

    /** Whether speech was heard in a hands-free note (set while recording). */
    @Volatile
    private var spoke = true

    /** One line about the last hands-free note's levels, for tuning (no audio). */
    @Volatile
    var summary: String? = null

    /** Live input level, 0..1, for the UI meter. */
    @Volatile
    var level = 0f
        private set

    /**
     * Per-buffer RMS of the note being recorded, one entry per read
     * buffer ([RATE]/20 samples = one [VoiceTrim] frame), measured in
     * the read loop as the audio arrives. This is the overlap the
     * on-device transcription gets from the recording: the silence
     * analysis [VoiceTrim] needs after the note ends is already done,
     * so the post-stop path never re-scans the audio for energy.
     * (The recogniser's own feature extraction cannot overlap this
     * way — SenseVoice's offline API consumes a finished waveform —
     * so the conversion to float samples still happens at decode
     * time, on the trimmed audio only.) The array itself is a field,
     * grown by doubling and reused across notes.
     */
    private var rmsBuf = DoubleArray(256)
    private var rmsCount = 0

    /** The live silence trim for the current note, when [start] was asked for it. */
    private var liveNote: LiveTrimmedNote? = null

    /** [rmsBuf] as of the last [stopPcm]: the finished note's energy map. */
    @Volatile
    private var stoppedFrameRms = DoubleArray(0)

    /** The energy map of the most recently stopped note (see the rmsBuf doc); empty if none. */
    fun lastFrameRms(): DoubleArray = stoppedFrameRms

    private fun addRms(value: Double) {
        if (rmsCount == rmsBuf.size) rmsBuf = rmsBuf.copyOf(rmsBuf.size * 2)
        rmsBuf[rmsCount++] = value
    }

    /**
     * Start recording. [onLimit] fires when the note should end on its own:
     * at [MAX_SECONDS], or with [endOnSilence] once speech has been followed
     * by [SILENCE_MS] of quiet (or nothing was said within [NO_SPEECH_MS]).
     * [trimLive] drops silence as it is recorded (see [LiveTrimmedNote]);
     * callers pass it when the note is headed for on-device transcription,
     * whose fallback audio is then the trimmed note as well.
     */
    @SuppressLint("MissingPermission") // checked by the caller before start()
    fun start(endOnSilence: Boolean = false, noiseFloor: Double = 60.0, trimLive: Boolean = false, onLimit: () -> Unit): Boolean {
        val minBuf = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuf <= 0) return false
        // The same MicInput fallback as the wake listener: on some HALs
        // VOICE_RECOGNITION alone won't open, or opens but stays silent.
        val opened = MicInput.open(RATE, maxOf(minBuf, RATE), preferredSource(), log) ?: return false
        val record = opened.record
        val source = opened.source
        var sourceNoted = false
        synchronized(pcm) { pcm.reset() }
        rmsCount = 0
        liveNote = if (trimLive) LiveTrimmedNote() else null
        stoppedFrameRms = DoubleArray(0)
        spoke = !endOnSilence
        recording = true
        record.startRecording()
        worker = thread(name = "voice-note") {
            val buf = readBuf
            val bytes = readBytes
            val started = System.currentTimeMillis()
            var heardSpeech = false
            var quietSince = 0L
            // Adaptive: speech is well above the room's background, silence is back near it.
            var floor = noiseFloor
            val speechAbove = { maxOf(floor * 2.5, floor + 90, MIN_SPEECH_RMS) }
            val silenceBelow = { maxOf(floor * 1.7, floor + 45) }
            var peakRms = 0.0
            var reason = "button"
            try {
                while (recording) {
                    val n = record.read(buf, 0, buf.size)
                    if (n <= 0) continue
                    bytes.clear()
                    var peak = 0
                    for (i in 0 until n) {
                        bytes.putShort(buf[i])
                        peak = maxOf(peak, kotlin.math.abs(buf[i].toInt()))
                    }
                    level = peak / 32768f
                    onLevel(level)
                    // The buffer's energy, measured as it arrives (see
                    // the rmsBuf doc): the transcription's silence
                    // analysis reuses this instead of re-scanning.
                    var sumSq = 0.0
                    for (i in 0 until n) sumSq += buf[i].toDouble() * buf[i]
                    val rms = kotlin.math.sqrt(sumSq / n)
                    val live = liveNote
                    if (live != null) {
                        live.writeFrame(bytes.array(), n * 2, rms)
                    } else {
                        addRms(rms)
                        synchronized(pcm) { pcm.write(bytes.array(), 0, n * 2) }
                    }
                    if (!sourceNoted && peak > 0) {
                        // Real input on this source: remember it so the
                        // next recording (and the wake listener) start here.
                        sourceNoted = true
                        log("マイク入力を確認しました（音源： ${MicInput.sourceName(source)}）")
                        if (preferredSource() != source) onWorkingSource(source)
                    }
                    if (endOnSilence) {
                        val now = System.currentTimeMillis()
                        peakRms = maxOf(peakRms, rms)
                        if (rms > speechAbove()) {
                            heardSpeech = true
                            spoke = true
                            quietSince = 0L
                        } else if (rms < silenceBelow()) {
                            if (quietSince == 0L) quietSince = now
                            // Keep learning the room while nobody's talking yet.
                            if (!heardSpeech) floor = floor * 0.9 + rms * 0.1
                        }
                        val done = when {
                            heardSpeech && quietSince != 0L && now - quietSince >= SILENCE_MS -> "silence".also { reason = it }
                            !heardSpeech && now - started >= NO_SPEECH_MS -> "no speech".also { reason = it }
                            now - started >= HANDS_FREE_MAX_MS -> "time limit".also { reason = it }
                            else -> null
                        }
                        if (done != null) {
                            recording = false
                            onLimit()
                        }
                    }
                    // The duration cap is a clock check, not a byte
                    // count: with the live trim the stored bytes grow
                    // slower than real time, and the cap is about time.
                    if (System.currentTimeMillis() - started >= MAX_SECONDS * 1000L) {
                        recording = false
                        onLimit()
                    }
                }
            } finally {
                record.stop()
                record.release()
                level = 0f
                if (endOnSilence) {
                    summary = "ハンズフリーのメモ： ノイズ床 %.0f、最大 %.0f、発話しきい値 %.0f、%s で終了（%.1f 秒）"
                        .format(noiseFloor, peakRms, speechAbove(), reason, (System.currentTimeMillis() - started) / 1000.0)
                }
            }
        }
        return true
    }

    /**
     * Stops and returns the note as raw PCM (16 kHz mono PCM16, no WAV
     * header), or null if it was too short, or (hands-free) nobody
     * spoke. This is the primary exit: [stop] wraps it for callers
     * that want the WAV directly.
     */
    fun stopPcm(): ByteArray? {
        recording = false
        if (worker != Thread.currentThread()) worker?.join(1000)
        worker = null
        val live = liveNote
        liveNote = null
        val data: ByteArray
        if (live != null) {
            val (pcmBytes, rmsArr) = live.finish()
            data = pcmBytes
            stoppedFrameRms = rmsArr
        } else {
            stoppedFrameRms = rmsBuf.copyOf(rmsCount)
            data = synchronized(pcm) { pcm.toByteArray() }
        }
        if (!shouldSend(spoke, data.size)) return null
        return data
    }

    /** Stops and returns the note as WAV, or null under the same rules as [stopPcm]. */
    fun stop(): ByteArray? = stopPcm()?.let { wav(it) }

    fun cancel() {
        recording = false
        worker?.join(1000)
        worker = null
        liveNote = null
    }

    companion object {
        const val RATE = 16_000
        const val MAX_SECONDS = 90
        const val MIN_MS = 400
        const val MIN_SPEECH_RMS = 120.0
        const val SILENCE_MS = 700L
        const val NO_SPEECH_MS = 6_000L
        const val HANDS_FREE_MAX_MS = 25_000L

        /**
         * Whether a finished note may be sent at all: only when speech
         * was actually heard during it, and it is at least [MIN_MS]
         * long. A note that captured nothing spoken is never sent.
         * Every recording path (wake word, talk button, follow-up,
         * barge-in, max-duration cutoff) ends in [stopPcm], so this is
         * the single gate they all share.
         */
        fun shouldSend(spoke: Boolean, pcmBytes: Int): Boolean =
            spoke && pcmBytes >= RATE * 2 * MIN_MS / 1000

        fun wav(pcm: ByteArray, rate: Int = RATE): ByteArray {
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray()); putInt(36 + pcm.size); put("WAVE".toByteArray())
                put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(1)
                putInt(rate); putInt(rate * 2); putShort(2); putShort(16)
                put("data".toByteArray()); putInt(pcm.size)
            }
            return header.array() + pcm
        }
    }
}
