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

    /**
     * Where sealed head segments of the live-trimmed note go while
     * recording continues (round-3 lightweighting): the transcription
     * stream's offer sink, armed by GadgetService for the notes it
     * streams. Null = no streaming; the note is kept whole, as before.
     */
    @Volatile
    var sealedConsumer: ((ByteArray) -> Unit)? = null

    /**
     * The stream batch size for the current note, in frames
     * (round-9 lightweighting, see [StreamBatchPolicy]): the
     * service installs a provider that enlarges the batch under
     * thermal or memory pressure; the default is the normal batch,
     * exactly the pre-round-9 behaviour.
     */
    @Volatile
    var streamBatchFrames: () -> Int = { VoiceChunks.BATCH_FRAMES }

    /** Bytes handed to [sealedConsumer] during the current note (the rest is still in the live note). */
    private var drainedBytes = 0

    /**
     * A microphone opened ahead of the next note (see [prepare]),
     * with its audio effects already attached. Consumed by [start].
     */
    private var prepared: MicInput.Opened? = null
    private var preparedEffects: AudioEffects.Attached? = null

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
    /**
     * Open the microphone ahead of the next note (round-3
     * lightweighting), so [start] skips the open — the source trial
     * and initialisation are the talk path's fixed setup latency,
     * paid here, between turns, instead. Called after a turn ends;
     * deliberately NOT called before the wake listener's first open
     * at service start, so the listener wins the microphone on
     * single-record HALs. A failed open is a silent no-op: [start]
     * opens fresh, exactly as it did before this existed. The
     * prepared record is initialised but not recording — it captures
     * nothing and holds no audio until [start] consumes it.
     * [releasePrepared] gives it back (the wake listener is about
     * to (re)start, or the service is going away).
     */
    fun prepare() {
        if (recording || prepared != null) return
        val minBuf = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuf <= 0) return
        val opened = MicInput.open(RATE, maxOf(minBuf, RATE), preferredSource(), log) ?: return
        prepared = opened
        preparedEffects = AudioEffects.attach(opened.record)
    }

    /** Release a record opened by [prepare] without using it. */
    fun releasePrepared() {
        preparedEffects?.release()
        preparedEffects = null
        prepared?.record?.let { runCatching { it.release() } }
        prepared = null
    }

    /**
     * Adopt a microphone the wake listener parked at the wake →
     * talk handoff (round-5 lightweighting, see WakeWord): the
     * device is already open on a source that demonstrably delivers
     * input, so the note skips the open entirely. The adopted
     * record takes the [prepare] slot (any record prepared earlier
     * is released — the parked one is fresher and proven), and its
     * effects are attached exactly as a prepared record's are. If a
     * note is somehow already recording, the adopted record is
     * released instead of leaked.
     */
    fun adoptPrepared(opened: MicInput.Opened) {
        if (recording) {
            runCatching { opened.record.release() }
            return
        }
        releasePrepared()
        prepared = opened
        preparedEffects = AudioEffects.attach(opened.record)
    }

    @SuppressLint("MissingPermission") // checked by the caller before start()
    fun start(endOnSilence: Boolean = false, noiseFloor: Double = 60.0, trimLive: Boolean = false, onLimit: () -> Unit): Boolean {
        val minBuf = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuf <= 0) return false
        // The same MicInput fallback as the wake listener: on some HALs
        // VOICE_RECOGNITION alone won't open, or opens but stays silent.
        // A record prepared ahead of this note (see prepare) is used
        // first; its effects come with it.
        val preOpened = prepared
        prepared = null
        val preEffects = preparedEffects
        preparedEffects = null
        val opened = preOpened ?: MicInput.open(RATE, maxOf(minBuf, RATE), preferredSource(), log)
            ?: run {
                preEffects?.release()
                return false
            }
        val record = opened.record
        val source = opened.source
        // Platform audio effects (round-3 lightweighting): noise
        // suppression / gain / echo cancellation computed by the
        // audio HAL where it offers them. Best-effort — an absent
        // effect changes nothing, and setup can never fail the note.
        val effects = preEffects ?: AudioEffects.attach(record)
        var sourceNoted = false
        synchronized(pcm) { pcm.reset() }
        rmsCount = 0
        drainedBytes = 0
        // The live trim's speech floor follows the room (round-3
        // lightweighting): [noiseFloor] is the wake listener's
        // learned ambient level, calibrated by NoiseCalibrator. The
        // post-stop trim in SenseVoice uses the same calibration of
        // the same reading, so the two stages agree on what speech
        // is and the live stage never drops what the later one
        // would have kept at the same floor.
        liveNote = if (trimLive) LiveTrimmedNote(speechRmsMin = NoiseCalibrator.speechFloor(noiseFloor)) else null
        stoppedFrameRms = DoubleArray(0)
        spoke = !endOnSilence
        recording = true
        // A prepared record can have gone stale while it waited (the
        // audio server restarted): if it won't start, fall back to a
        // fresh open, once — the note must not die with the shortcut.
        var activeRecord = record
        var activeSource = source
        var activeEffects = effects
        try {
            activeRecord.startRecording()
        } catch (e: Exception) {
            activeEffects.release()
            runCatching { activeRecord.release() }
            if (preOpened == null) return false
            val fresh = MicInput.open(RATE, maxOf(minBuf, RATE), preferredSource(), log) ?: return false
            activeRecord = fresh.record
            activeSource = fresh.source
            activeEffects = AudioEffects.attach(activeRecord)
            try {
                activeRecord.startRecording()
            } catch (e2: Exception) {
                activeEffects.release()
                runCatching { activeRecord.release() }
                return false
            }
        }
        val streamSink = sealedConsumer
        worker = thread(name = "voice-note") {
            // The capture worker is an audio-path thread (round-5
            // lightweighting): audio priority, so a busy UI can't
            // make it drop buffers mid-note.
            AudioThreads.pinAudioPriority()
            val buf = readBuf
            val bytes = readBytes
            val started = System.currentTimeMillis()
            var heardSpeech = false
            var drainCheckCounter = 0
            var quietSince = 0L
            // Adaptive: speech is well above the room's background, silence is back near it.
            var floor = noiseFloor
            val speechAbove = { maxOf(floor * 2.5, floor + 90, MIN_SPEECH_RMS) }
            val silenceBelow = { maxOf(floor * 1.7, floor + 45) }
            var peakRms = 0.0
            var reason = "button"
            try {
                while (recording) {
                    val n = activeRecord.read(buf, 0, buf.size)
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
                    // The shared computation (round-6 lightweighting,
                    // see PcmEnergy); the peak above stays its own
                    // loop because the level meter wants the peak,
                    // a different quantity.
                    val rms = PcmEnergy.rmsSamples(buf, 0, n)
                    val live = liveNote
                    if (live != null) {
                        live.writeFrame(bytes.array(), n * 2, rms)
                        // The overlap (round-3 lightweighting): once
                        // the live note's head is final — speech the
                        // still-growing tail can no longer change —
                        // hand it to the transcription stream, so its
                        // decode runs while the user is still talking
                        // instead of all of it starting at the stop.
                        // The cadence is batched (round 4): a part
                        // goes out at ~2 s of sealed speech or at a
                        // pause boundary, not on every read buffer.
                        if (streamSink != null) {
                            // The drain DECISION is evaluated every
                            // DRAIN_CHECK_FRAMES buffers, not every
                            // buffer (round-8 hot-loop audit): the
                            // sealed-RMS copy it needs is O(sealed)
                            // and the batching policy only ever acts
                            // on ~2 s of sealed speech or a pause
                            // boundary, so checking at 500 ms
                            // intervals sends the same parts, at most
                            // half a second later within the same
                            // note — the finish path is unchanged.
                            drainCheckCounter++
                            if (drainCheckCounter >= DRAIN_CHECK_FRAMES) {
                                drainCheckCounter = 0
                                val sealed = live.sealedFrameCount()
                                val drain = VoiceChunks.streamDrainFrames(
                                    sealed, live.sealedRms(sealed), VoiceTrim.FRAME_SAMPLES,
                                    live.trailingSilenceFrames(), streamBatchFrames())
                                if (drain > 0) {
                                    val (segPcm, segRms) = live.drainSealed(drain)
                                    drainedBytes += segPcm.size
                                    // An all-silence segment is
                                    // drained and discarded without
                                    // reaching the transcription
                                    // stream (round-9 lightweighting,
                                    // see StreamSilence): it could
                                    // only decode to nothing. A
                                    // segment with any frame at the
                                    // speech floor is never skipped.
                                    if (!StreamSilence.allSilent(segRms)) {
                                        streamSink(segPcm)
                                    }
                                }
                            }
                        }
                    } else {
                        addRms(rms)
                        synchronized(pcm) { pcm.write(bytes.array(), 0, n * 2) }
                    }
                    if (!sourceNoted && peak > 0) {
                        // Real input on this source: remember it so the
                        // next recording (and the wake listener) start here.
                        sourceNoted = true
                        log("マイク入力を確認しました（音源： ${MicInput.sourceName(activeSource)}）")
                        if (preferredSource() != activeSource) onWorkingSource(activeSource)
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
                activeEffects.release()
                runCatching { activeRecord.stop() }
                activeRecord.release()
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
     *
     * When a [sealedConsumer] was armed for this note, the returned
     * bytes are the note's TAIL — its sealed head already left
     * through the consumer while recording — and the send gate
     * judges head + tail together. The consumer's owner reassembles
     * the whole note when it needs it (the audio fallback).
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
        // The send gate judges the whole note: with streaming, part
        // of it already left through the sealed consumer and [data]
        // is only the tail (see drainedBytes).
        if (!shouldSend(spoke, drainedBytes + data.size)) return null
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
        /** Buffers between streamed-drain decisions (10 × 50 ms = 500 ms; see the read loop). */
        const val DRAIN_CHECK_FRAMES = 10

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
