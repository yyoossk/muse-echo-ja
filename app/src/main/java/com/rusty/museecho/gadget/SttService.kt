package com.rusty.museecho.gadget

import android.app.ActivityManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Debug
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import android.os.PowerManager
import android.os.Process
import android.os.SharedMemory
import java.io.File

/**
 * The transcription process (":stt" in the manifest): hosts
 * [SenseVoiceEngine] — the sherpa-onnx recogniser — apart from the
 * main app process, so the recogniser's several-hundred-MB resident
 * footprint, its decode spikes, and any native crash land here
 * instead of in the app the user is looking at. The system can also
 * reclaim this whole process under memory pressure without touching
 * the main one; the next transcription then just rebinds and, if the
 * recogniser is gone, the note falls back to audio as always.
 *
 * Protocol: [SttProtocol]. Transcription requests arrive with the
 * note's (already silence-trimmed) PCM out of band — a shared-memory
 * region on API 27+, else a cache file, because the audio is far
 * too big for a Binder transaction — and are worked strictly one at
 * a time on this service's single decode thread: there is one
 * recogniser, and a second would double the model.
 *
 * The idle release lives here too (a per-minute ticker asking
 * [SenseVoiceEngine] whether the resident recogniser has sat unused
 * past [SenseVoiceMemory]'s bound for the current memory situation),
 * because the state it watches — the recogniser and its last use —
 * lives in this process. The same ticker runs the whole-process
 * idle exit (round-8, see [SttIdleExit]): long after the
 * recogniser release, an untouched process exits and is restarted
 * by the client's next bind. The same ticker runs the process's memory
 * self-watch (round 4): over [SttMemoryWatch]'s high watermark the
 * recogniser is released, and a process still over the critical
 * mark after that exits so the next note rebinds to a fresh one.
 * Thermal state is watched here too: the engine reads it when it
 * builds a recogniser (thread cap), and a CRITICAL status releases
 * the resident recogniser so the device can cool.
 */
class SttService : Service() {
    // The decode thread runs at audio thread priority (round-5
    // lightweighting): SenseVoiceEngine already raises the priority
    // for the decode call itself; pinning the thread covers the
    // dispatch and payload handling around it too, so the whole
    // transcription path stops competing with the main process's UI.
    private val thread = object : HandlerThread("stt-decode") {
        override fun onLooperPrepared() {
            AudioThreads.pinAudioPriority()
        }
    }.apply { start() }
    private val cancelled = CancelTracker()

    /** In-flight streamed transcriptions (see [SttProtocol.MSG_STREAM_PART]). */
    private val streams = SttStreams()

    /** The memory self-watch already released the recogniser once (see [SttMemoryWatch]). */
    @Volatile
    private var releasedForMemory = false

    /**
     * When this process last did transcription work (a decode or
     * a preload); 0 until the first request. The idle exit
     * ([SttIdleExit]) reads it — written on the decode thread,
     * read on the same thread's ticker.
     */
    @Volatile
    private var lastActivityMs = 0L

    /**
     * The last few gaps between activities (round-9 lightweighting,
     * see [SttIdleExit.adaptiveIdleMs]): each new activity appends
     * the time since the previous one (capped at 2 h), and only the
     * newest [MAX_GAPS] are kept. Written and read on the decode
     * thread (the ticker runs there too).
     */
    private val activityGaps = ArrayDeque<Long>()

    /** Note activity at [nowMs]: stamp it and record the gap since the previous activity. */
    private fun recordActivity(nowMs: Long) {
        val prev = lastActivityMs
        lastActivityMs = nowMs
        if (prev > 0L && nowMs > prev) {
            activityGaps.addLast(minOf(nowMs - prev, SttIdleExit.MAX_GAP_MS))
            while (activityGaps.size > MAX_GAPS) activityGaps.removeFirst()
        }
    }

    private val handler = object : Handler(thread.looper) {
        override fun handleMessage(msg: Message) {
            when (msg.what) {
                SttProtocol.MSG_TRANSCRIBE -> {
                    val id = msg.data.getInt(SttProtocol.KEY_ID, -1)
                    val replyTo = msg.replyTo
                    var text = ""
                    var failure = SttFailure.NONE
                    if (!cancelled.isCancelled(id)) {
                        val outcome = payloadBytes(msg.data)?.let {
                            decodeBytes(id, it, frameRms = msg.data.getDoubleArray(SttProtocol.KEY_FRAME_RMS))
                        }
                        if (outcome != null) {
                            text = outcome.text
                            failure = outcome.failure
                        } else {
                            // The audio never reached the service:
                            // the attempt died before it could decode.
                            failure = SttFailure.DECODE_FAILED
                        }
                    } else {
                        discardPayload(msg.data)
                    }
                    replyResult(replyTo, id, text, failure)
                }
                SttProtocol.MSG_STREAM_PART -> {
                    val id = msg.data.getInt(SttProtocol.KEY_ID, -1)
                    if (id >= 0) {
                        if (streams.isOpen(id) || (!cancelled.isCancelled(id) && streams.begin(id))) {
                            payloadBytes(msg.data)?.let { streams.addPart(id, decodeBytes(id, it, streaming = true).text) }
                        } else {
                            discardPayload(msg.data)
                        }
                    }
                }
                SttProtocol.MSG_STREAM_FINISH -> {
                    val id = msg.data.getInt(SttProtocol.KEY_ID, -1)
                    val replyTo = msg.replyTo
                    var text: String? = null
                    var failure = SttFailure.NONE
                    if (id >= 0 && !cancelled.isCancelled(id)) {
                        // An empty tail carries no payload at all
                        // (the client stages nothing for it), so a
                        // missing payload here is normal — only a
                        // decode that actually ran reports a stage.
                        val tail = payloadBytes(msg.data)?.let {
                            val outcome = decodeBytes(id, it, streaming = true)
                            failure = outcome.failure
                            outcome.text
                        } ?: ""
                        text = streams.finish(id, tail)
                    } else {
                        discardPayload(msg.data)
                    }
                    // A stream that never opened (or was cancelled)
                    // finishes as a failed transcription: "" — the
                    // client sends the note as audio, as always.
                    replyResult(replyTo, id, text ?: "", failure)
                }
                SttProtocol.MSG_PRELOAD -> {
                    // Building the recogniser is decode-class work:
                    // pin for it, then back to idle (round-7, see
                    // decodeBytes).
                    recordActivity(System.currentTimeMillis())
                    AudioThreads.pinAudioPriority()
                    runCatching { SenseVoiceEngine.preload(applicationContext) }
                    AudioThreads.lowerToBackground()
                }
                SttProtocol.MSG_RELEASE -> SenseVoiceEngine.release()
                SttProtocol.MSG_CANCEL -> {
                    msg.data.getIntArray(SttProtocol.KEY_IDS)?.forEach {
                        cancelled.mark(it)
                        streams.cancel(it)
                    }
                }
            }
        }

        /**
         * The request's audio: the shared-memory region when one was
         * sent (mapped read-only, copied out, closed), else the
         * cache file's bytes (the file is deleted either way — the
         * client's own cleanup covers paths where it never got here).
         */
        @Suppress("DEPRECATION")
        private fun payloadBytes(data: Bundle): ByteArray? {
            val shm = runCatching { data.getParcelable<SharedMemory>(SttProtocol.KEY_SHM) }.getOrNull()
            if (shm != null) {
                val bytes = runCatching {
                    val buf = shm.mapReadOnly()
                    try {
                        // A pooled region may be larger than the
                        // payload (round 10): the true length rides
                        // the message; absent, the whole region is
                        // the payload, as before.
                        val declared = data.getInt(SttProtocol.KEY_LENGTH, -1)
                        val count = if (declared >= 0 && declared <= buf.remaining()) declared else buf.remaining()
                        ByteArray(count).also { buf.get(it) }
                    } finally {
                        SharedMemory.unmap(buf)
                    }
                }.getOrNull()
                runCatching { shm.close() }
                return bytes
            }
            val path = data.getString(SttProtocol.KEY_PATH) ?: return null
            val file = File(path)
            val bytes = runCatching { file.readBytes() }.getOrNull()
            runCatching { file.delete() }
            return bytes
        }

        /** Drop a request's audio without reading it (a cancelled request nobody will decode). */
        @Suppress("DEPRECATION")
        private fun discardPayload(data: Bundle) {
            runCatching { data.getParcelable<SharedMemory>(SttProtocol.KEY_SHM) }?.getOrNull()
                ?.let { runCatching { it.close() } }
            data.getString(SttProtocol.KEY_PATH)?.let { runCatching { File(it).delete() } }
        }

        /**
         * Decode [pcm] on the engine. Cancellation is consulted
         * between the decode's chunks (round 4): a request the user
         * talked over stops starting new chunks instead of running
         * to the end for a result that will be thrown away.
         *
         * Thread priority follows the work (round-7
         * lightweighting): this thread sits at background priority
         * while idle (see [AudioThreads.lowerToBackground]) and is
         * pinned back to audio priority for the decode itself, so
         * an idle :stt process never holds a priority it isn't
         * using. [streaming] selects the recogniser's per-path
         * thread count (see SenseVoiceConfig.threadsForPath).
         *
         * The outcome carries why a blank result is blank: a
         * decode that threw is an abnormal termination, a known
         * stage (model load / memory gate) rides the engine's own
         * record, and anything else is a genuine empty result.
         */
        private fun decodeBytes(id: Int, pcm: ByteArray, streaming: Boolean = false, frameRms: DoubleArray? = null): DecodeOutcome {
            recordActivity(System.currentTimeMillis())
            AudioThreads.pinAudioPriority()
            SenseVoiceEngine.lastDecodeFailure = SttFailure.NONE
            try {
                val result = runCatching {
                    SenseVoiceEngine.transcribe(applicationContext, pcm, streaming, frameRms) { cancelled.isCancelled(id) }
                }
                val text = result.getOrDefault("")
                val failure = when {
                    text.isNotEmpty() -> SttFailure.NONE
                    result.isFailure -> SttFailure.DECODE_FAILED
                    else -> SenseVoiceEngine.lastDecodeFailure
                }
                return DecodeOutcome(text, failure)
            } finally {
                AudioThreads.lowerToBackground()
            }
        }

        private fun replyResult(replyTo: Messenger?, id: Int, text: String, failure: Int = SttFailure.NONE) {
            if (replyTo == null || id < 0) return
            val reply = Message.obtain(null, SttProtocol.MSG_RESULT)
            reply.data = Bundle().apply {
                putInt(SttProtocol.KEY_ID, id)
                putString(SttProtocol.KEY_TEXT, text)
                putInt(SttProtocol.KEY_FAILURE, failure)
            }
            runCatching { replyTo.send(reply) }
        }
    }

    private val messenger = Messenger(handler)

    /** A decode's text plus why it produced none (see [SttFailure]). */
    private data class DecodeOutcome(val text: String, val failure: Int)

    /** Per-minute: idle release + the memory self-watch (see the class doc). */
    private val idleTicker = object : Runnable {
        override fun run() {
            val am = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val avail = am?.let {
                val info = ActivityManager.MemoryInfo()
                it.getMemoryInfo(info)
                info.availMem
            } ?: Long.MAX_VALUE
            SenseVoiceEngine.releaseIfIdle(System.currentTimeMillis(), avail)
            watchOwnMemory()
            // Whole-process idle exit (round-8 lightweighting, see
            // SttIdleExit): long after the recogniser's own idle
            // release, with nothing resident and no stream open,
            // the process itself goes — the client's next request
            // rebinds (restarting it) through the existing path,
            // exactly as after an OS reclaim. stopSelf first so
            // the service bookkeeping unwinds the ordinary way.
            if (SttIdleExit.shouldExit(
                    lastActivityMs = lastActivityMs,
                    nowMs = System.currentTimeMillis(),
                    recognizerResident = SenseVoiceEngine.recognizerResident,
                    streamsOpen = streams.openCount() > 0,
                    idleMs = SttIdleExit.adaptiveIdleMs(activityGaps.toList()),
                )
            ) {
                stopSelf()
                Process.killProcess(Process.myPid())
            }
            handler.postDelayed(this, IDLE_TICK_MS)
        }
    }

    /**
     * The process's own footprint check (round 4): over the high
     * watermark the recogniser is released; still over the critical
     * mark at the next check after that, the process exits and the
     * next note rebinds to a fresh one (pending notes fail over to
     * audio, exactly as if the OS had reclaimed the process).
     */
    private fun watchOwnMemory() {
        val pssBytes = Debug.getPss() * 1024L
        when (SttMemoryWatch.decide(pssBytes, releasedForMemory)) {
            SttMemoryWatch.Action.RELEASE -> {
                SenseVoiceEngine.release()
                releasedForMemory = true
            }
            SttMemoryWatch.Action.RESTART -> Process.killProcess(Process.myPid())
            SttMemoryWatch.Action.NONE -> {
                if (pssBytes < SttMemoryWatch.HIGH_PSS_BYTES) releasedForMemory = false
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        sweepStaleStagingFiles()
        watchThermal()
        handler.postDelayed(idleTicker, IDLE_TICK_MS)
    }

    /**
     * Crash leftovers (round 4): staging files neither side cleaned
     * up because a process died mid-note. Only files older than
     * [SttFileSweep.STALE_MS] go — a live note's file is seconds old.
     */
    private fun sweepStaleStagingFiles() {
        val now = System.currentTimeMillis()
        runCatching {
            cacheDir.listFiles()?.forEach { f ->
                if (SttFileSweep.isStagingName(f.name) && SttFileSweep.isStale(f.lastModified(), now)) {
                    f.delete()
                }
            }
        }
    }

    /**
     * Thermal state (round 4): the engine caps its decode threads by
     * it at build time, and a CRITICAL reading releases the resident
     * recogniser outright so the device can cool down.
     */
    private fun watchThermal() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        SenseVoiceEngine.thermalStatus = pm.currentThermalStatus
        runCatching {
            pm.addThermalStatusListener({ r -> handler.post(r) }, PowerManager.OnThermalStatusChangedListener { status ->
                SenseVoiceEngine.thermalStatus = status
                if (ThermalPolicy.shouldRelease(status)) SenseVoiceEngine.release()
            })
        }
    }

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        SenseVoiceEngine.releaseForTrim(level)
    }

    override fun onDestroy() {
        handler.removeCallbacks(idleTicker)
        SenseVoiceEngine.release()
        thread.quitSafely()
        super.onDestroy()
    }

    private companion object {
        const val IDLE_TICK_MS = 60_000L

        /** Inter-activity gaps kept for the adaptive idle bound (see [activityGaps]). */
        const val MAX_GAPS = 8
    }
}
