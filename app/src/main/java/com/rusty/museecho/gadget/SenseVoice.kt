package com.rusty.museecho.gadget

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.SharedMemory
import android.system.OsConstants
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * The main process's side of on-device transcription: an IPC facade
 * over the ":stt" process ([SttService] / [SenseVoiceEngine]), with
 * the same shape the in-process implementation had — [transcribe],
 * [preload], [release], [releaseForTrim] — so GadgetService's voice
 * path is unchanged in structure.
 *
 * Why the split (round-2 lightweighting): the recogniser is the
 * biggest, spikiest memory consumer the app has. In its own process,
 * a decode stall or an OOM kill costs the transcription process
 * only; the app the user is looking at keeps its heap, and the
 * system can reclaim the whole :stt process when it needs memory.
 * A side effect the design relies on: this process never loads the
 * sherpa native library at all (there is not a single sherpa import
 * in this file) — and when the 「端末で文字起こしする」 setting is
 * off, GadgetService never calls in here, the :stt process is never
 * even started, and no recogniser code runs anywhere.
 *
 * Failure shape, unchanged from the in-process days: anything that
 * goes wrong — model absent or not yet verified, a model download
 * holding [HeavyWorkGate], critically low memory, a dead :stt
 * process, a timeout — returns "" and the caller sends the note as
 * audio. A turn is never lost to the transcription attempt. WHY it
 * failed is kept in [lastFailure], so the caller can show the user
 * the reason on screen instead of letting the fallback stay silent.
 *
 * [transcribe] blocks its calling (background) thread while the
 * :stt process decodes; [cancelCurrent] unblocks it early when the
 * user starts a new turn over the decode — the native decode itself
 * can't be interrupted mid-chunk, but (round 4) the :stt side now
 * checks the cancellation between chunks and stops starting new
 * ones, and the result is discarded either way.
 */
object SenseVoice {
    /** How long [transcribe] waits for the :stt process to come up. */
    private const val BIND_WAIT_MS = 5_000L

    /**
     * How long [transcribe] waits for a transcript. Generous on
     * purpose: the in-process decode had no timeout at all, and a
     * timeout here only converts a slow success into an audio send.
     */
    private const val TRANSCRIBE_WAIT_MS = 300_000L

    private val nextId = AtomicInteger(1)
    private val pending = ConcurrentHashMap<Int, Pending>()
    private val cancelled = CancelTracker()

    private class Pending {
        val latch = CountDownLatch(1)

        @Volatile
        var text: String? = null

        /** The :stt side's failure stage for this reply (see [SttFailure]); NONE when the reply carries text. */
        @Volatile
        var failure: Int = SttFailure.NONE

        /** The reply arrived after the user talked over this request, so its text was discarded. */
        @Volatile
        var cancelled: Boolean = false
    }

    /**
     * Why the most recent [transcribe] / [openStream] /
     * [StreamSession.finish] attempt produced no transcription,
     * when it didn't (see [AudioFallback]); null when the last
     * attempt succeeded, or none has run yet. GadgetService reads
     * this after a failed attempt to show the user why the note
     * went as audio.
     */
    @Volatile
    var lastFailure: AudioFallback? = null
        private set

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var remote: Messenger? = null

    @Volatile
    private var bound = false
    private var connectLatch: CountDownLatch? = null

    private val replies = Messenger(Handler(Looper.getMainLooper()) { msg ->
        if (msg.what == SttProtocol.MSG_RESULT) {
            val id = msg.data.getInt(SttProtocol.KEY_ID, -1)
            val p = pending.remove(id)
            if (p != null) {
                // A request the user talked over: its text is dropped,
                // exactly once (see CancelTracker).
                if (cancelled.consume(id)) {
                    p.text = msg.data.getString(SttProtocol.KEY_TEXT)
                    p.failure = msg.data.getInt(SttProtocol.KEY_FAILURE, SttFailure.NONE)
                } else {
                    p.cancelled = true
                }
                p.latch.countDown()
            }
        }
        true
    })

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            remote = binder?.let { Messenger(it) }
            bound = true
            connectLatch?.countDown()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            remote = null
            bound = false
            failAllPending()
        }

        // The binding is kept for the process's lifetime and reused
        // across notes (round-3 lightweighting): bind/unbind per note
        // paid a process start (or at least a service handshake) for
        // every transcription. Death of the :stt process surfaces as
        // onServiceDisconnected above (and, on newer Android, as
        // onBindingDied): both drop the handle, pending requests
        // fail into the audio fallback, and the next transcription
        // rebinds through ensureBound.
        override fun onBindingDied(name: ComponentName?) {
            remote = null
            bound = false
            failAllPending()
        }

        override fun onNullBinding(name: ComponentName?) {
            remote = null
            bound = false
            failAllPending()
        }
    }

    /**
     * Transcribe 16 kHz mono PCM16 (no WAV header) into Japanese
     * text; "" on any failure (see the class doc). [frameRms] is the
     * recorder's per-buffer energy map of this very note, when it has
     * one: the silence trim below reuses it instead of re-scanning
     * the audio. The trim runs here, in the main process, so only
     * the speech crosses to :stt (out of band — shared memory, or a
     * cache file on older devices; the audio is far too big for a
     * Binder transaction).
     */
    fun transcribe(context: Context, pcm16le: ByteArray, frameRms: DoubleArray? = null, ambientRms: Double = 0.0): String {
        val ctx = context.applicationContext
        if (!SenseVoiceModel.usable(ctx)) {
            // Files on the device but not (yet) verified: kick the
            // background verification off; this note goes as audio.
            val present = SenseVoiceModel.present(ctx)
            lastFailure = VoiceTurnRoute.unusableReason(present)
            if (present) SenseVoiceModel.ensureVerification(ctx)
            return ""
        }
        // Heavy-work gate: a model download owns the device right
        // now; the note goes as audio rather than queueing behind it.
        if (!HeavyWorkGate.beginTranscription()) {
            lastFailure = AudioFallback.DOWNLOAD_ACTIVE
            return ""
        }
        try {
            // Memory gate (see SenseVoiceMemory): only a critically
            // low reading skips the attempt now, and skipping no
            // longer releases the resident recogniser — a momentary
            // tight reading used to cost the next note a full reload
            // on top of the fallback. Trim and idle releases still
            // own the recogniser's lifetime.
            if (memoryCritical(ctx)) {
                lastFailure = AudioFallback.MEMORY_CRITICAL
                return ""
            }
            lastFailure = null
            // The trim's speech floor follows the room (round-3
            // lightweighting): the caller's ambient reading — the
            // wake listener's learned floor — when it has one, else
            // the note's own leading frames.
            val ambient = if (ambientRms > 0.0) ambientRms
                else NoiseCalibrator.ambientOf(frameRms ?: VoiceTrim.frameRms(pcm16le))
            // One pass (round-8 lightweighting, see AudioPrep):
            // the trim and the trimmed audio's own energy map come
            // out of the same analysis, and the map rides to :stt
            // with the request so the decode side never rescans
            // the audio for its chunk splitting.
            val prepared = AudioPrep.prepare(pcm16le, VoiceTrim.FRAME_SAMPLES, frameRms, NoiseCalibrator.speechFloor(ambient))
            val id = nextId.incrementAndGet()
            val staged = stageAudio(ctx, SttProtocol.FILE_PREFIX + id + SttProtocol.FILE_SUFFIX, prepared.pcm, pooled = true)
                ?: run {
                    lastFailure = AudioFallback.STT_DECODE_ABORTED
                    return ""
                }
            return try {
                // One rebind-and-retry on a process/connection
                // failure: the :stt process may have been reclaimed
                // or shut down since the last note, and a fresh
                // process serves the same note. Only process
                // failures retry — a reply that arrived (even an
                // empty one) is the decode's answer and is not
                // re-run. The reason recorded is the SECOND
                // attempt's stage when the first was retried (see
                // VoiceTurnRoute.reasonFor).
                var outcome = requestTranscript(ctx, id, staged, prepared.frameRms)
                if (VoiceTurnRoute.shouldRetry(outcome)) {
                    dropBinding()
                    outcome = requestTranscript(ctx, id, staged, prepared.frameRms)
                }
                lastFailure = VoiceTurnRoute.reasonFor(outcome)
                (outcome as? TranscriptOutcome.Replied)?.text.orEmpty()
            } finally {
                staged.close()
            }
        } finally {
            HeavyWorkGate.endTranscription()
        }
    }

    /**
     * One request's audio staged for the trip to :stt (round 4):
     * a shared-memory region when the device supports it, else a
     * cache file. [fill] puts whichever it is into the message;
     * [close] releases the client side once the message has been
     * sent (the service holds its own reference from the parcel).
     * For a file, close() deletes it — the :stt side deletes its own
     * copy after decoding too, so every path is covered exactly as
     * before; a staged file whose message was never sent is removed
     * here instead of being left for the startup sweep.
     */
    private class Staged(val shm: SharedMemory?, val file: File?, val pooled: Boolean = false, val byteCount: Int = 0) {
        fun fill(bundle: Bundle) {
            val s = shm
            val f = file
            if (s != null) {
                bundle.putParcelable(SttProtocol.KEY_SHM, s)
                // A pooled region may be larger than the payload:
                // the true length rides along (see SttProtocol).
                if (pooled) bundle.putInt(SttProtocol.KEY_LENGTH, byteCount)
            } else if (f != null) bundle.putString(SttProtocol.KEY_PATH, f.absolutePath)
        }

        fun close() {
            val s = shm
            if (s != null) {
                if (pooled) checkinRegion(s) else runCatching { s.close() }
            } else file?.delete()
        }
    }

    // -- Staging region pool (round-10 lightweighting) ----------------------
    //
    // Regions for the request/response paths (the one-shot
    // transcription and a stream's finish tail) are allocated once
    // and reused across notes: those paths close their staging only
    // after the :stt reply arrives, by which point the service has
    // copied the bytes out, so handing the region to the next note
    // cannot race the service's read. (The one exception is a reply
    // TIMEOUT: the abandoned decode may still be reading, and the
    // next note's staging can then garble ITS audio — but that
    // decode's result is discarded by definition, and the new
    // note's own bytes are fully written before its send, so the
    // new note is never the one harmed.) Stream PARTS deliberately do
    // NOT pool: they are fire-and-forget (no reply), so a part's
    // region could still be unread when the next part wants it —
    // parts keep their per-part regions, exactly as before.

    /** Regions currently free for reuse. Guarded by itself. */
    private val regionPool = ArrayDeque<SharedMemory>()

    /** A pooled region holding at least [sizeBytes], or a fresh one; null when allocation fails. */
    private fun checkoutRegion(sizeBytes: Int): SharedMemory? {
        synchronized(regionPool) {
            val it = regionPool.iterator()
            while (it.hasNext()) {
                val s = it.next()
                if (s.size >= sizeBytes) {
                    it.remove()
                    return s
                }
            }
        }
        return runCatching { SharedMemory.create("stt", SttTransport.capacityFor(sizeBytes)) }.getOrNull()
    }

    /** Return [shm] to the pool (or close it when the pool is full). */
    private fun checkinRegion(shm: SharedMemory) {
        synchronized(regionPool) {
            if (SttTransport.poolKeeps(regionPool.size)) {
                regionPool.addLast(shm)
                return
            }
        }
        runCatching { shm.close() }
    }

    /**
     * Stage [bytes] under the cache name [fileName]; null when even
     * the file staging failed. [pooled] asks for a reusable region
     * (see the pool note above); only the request/response paths
     * pass it.
     */
    private fun stageAudio(ctx: Context, fileName: String, bytes: ByteArray, pooled: Boolean = false): Staged? {
        if (SttTransport.useSharedMemory(Build.VERSION.SDK_INT, bytes.size)) {
            val shm = if (pooled) checkoutRegion(bytes.size) else runCatching {
                SharedMemory.create("stt", bytes.size)
            }.getOrNull()
            if (shm != null) {
                val filled = runCatching {
                    shm.setProtect(OsConstants.PROT_READ or OsConstants.PROT_WRITE)
                    val buf = shm.mapReadWrite()
                    try {
                        buf.put(bytes)
                    } finally {
                        SharedMemory.unmap(buf)
                    }
                    shm.setProtect(OsConstants.PROT_READ)
                    true
                }.getOrDefault(false)
                if (filled) return Staged(shm, null, pooled, bytes.size)
                // A region that couldn't be filled is not pooled:
                // it may be in an unknown protection state.
                runCatching { shm.close() }
            }
        }
        val f = File(ctx.cacheDir, fileName)
        return runCatching {
            f.outputStream().use { it.write(bytes) }
            Staged(null, f)
        }.getOrNull()
    }

    // -- Streamed transcription (round-3: recording/recognition overlap) --------

    /**
     * Open a streamed transcription for the note that is about to be
     * recorded, or null when transcription can't run (model not
     * usable, a download holding the gate, critically low memory,
     * no :stt process) — the caller then records as usual and the note takes
     * the one-shot path (or audio) at stop time, unchanged.
     *
     * The stream holds the heavy-work gate's transcription claim
     * from here to [StreamSession.finish]/[StreamSession.abort]:
     * the decode work starts during the recording, so the claim
     * does too (a download starting meanwhile waits, as it does for
     * a one-shot decode).
     */
    fun openStream(context: Context): StreamSession? {
        val ctx = context.applicationContext
        if (!SenseVoiceModel.usable(ctx)) {
            val present = SenseVoiceModel.present(ctx)
            lastFailure = VoiceTurnRoute.unusableReason(present)
            if (present) SenseVoiceModel.ensureVerification(ctx)
            return null
        }
        if (!HeavyWorkGate.beginTranscription()) {
            lastFailure = AudioFallback.DOWNLOAD_ACTIVE
            return null
        }
        try {
            // Same memory gate as [transcribe]: critically low
            // only, and no release of the resident recogniser.
            if (memoryCritical(ctx)) {
                lastFailure = AudioFallback.MEMORY_CRITICAL
                HeavyWorkGate.endTranscription()
                return null
            }
            if (!ensureBound(ctx)) {
                lastFailure = AudioFallback.STT_BIND_FAILED
                HeavyWorkGate.endTranscription()
                return null
            }
            lastFailure = null
            return StreamSession(ctx, nextId.incrementAndGet())
        } catch (e: Exception) {
            lastFailure = AudioFallback.STT_DECODE_ABORTED
            HeavyWorkGate.endTranscription()
            return null
        }
    }

    /** Send one sealed segment of stream [id] to the :stt process for immediate decoding. */
    internal fun streamPart(ctx: Context, id: Int, seq: Int, pcm: ByteArray): Boolean {
        val staged = stageAudio(ctx, SttProtocol.FILE_PREFIX + id + "-" + seq + SttProtocol.FILE_SUFFIX, pcm)
            ?: return false
        return try {
            val msg = Message.obtain(null, SttProtocol.MSG_STREAM_PART)
            msg.data = Bundle().apply {
                putInt(SttProtocol.KEY_ID, id)
                staged.fill(this)
            }
            val sent = send(msg)
            // A shared-memory region is safe to release here (the
            // service holds its own reference from the parcel); a
            // staged FILE is the service's to delete after decoding,
            // exactly as before — it goes only when the send failed
            // and the service will never see it.
            if (staged.shm != null) runCatching { staged.shm.close() }
            else if (!sent) staged.file?.delete()
            sent
        } catch (e: Exception) {
            staged.close()
            false
        }
    }

    /**
     * Finish stream [id] with the note's remaining tail (possibly
     * empty) and wait for the joined transcript; "" on any failure,
     * exactly like [transcribe]. The caller owns the gate claim and
     * ends it after this returns.
     */
    internal fun streamFinish(ctx: Context, id: Int, tail: ByteArray): String {
        val p = Pending()
        pending[id] = p
        val staged = if (tail.isNotEmpty()) {
            stageAudio(ctx, SttProtocol.FILE_PREFIX + id + SttProtocol.FILE_SUFFIX, tail, pooled = true) ?: run {
                // The tail couldn't be staged: fail the whole
                // transcription so the caller sends the full note
                // as audio rather than a partial transcript.
                pending.remove(id)
                lastFailure = AudioFallback.STT_DECODE_ABORTED
                return ""
            }
        } else null
        // One rebind retry, like the one-shot path (round-8): the
        // finish is the one message a stream cannot afford to lose
        // to a :stt shutdown window — its parts are already there.
        // No second, finish-level retry: if the process itself died
        // the parts died with it, so a re-sent finish to a fresh
        // process would answer "" for a stream that never opened;
        // the one-shot path (with its own retry) is the recovery
        // for a dead stream, not a finish re-send.
        val sent = sendOrRebind(ctx) {
            Message.obtain(null, SttProtocol.MSG_STREAM_FINISH).also { msg ->
                msg.data = Bundle().apply {
                    putInt(SttProtocol.KEY_ID, id)
                    staged?.fill(this)
                }
                msg.replyTo = replies
            }
        }
        if (!sent) {
            pending.remove(id)
            staged?.close()
            lastFailure = AudioFallback.STT_DECODE_ABORTED
            return ""
        }
        val done = p.latch.await(TRANSCRIBE_WAIT_MS, TimeUnit.MILLISECONDS)
        pending.remove(id)
        staged?.close()
        // The user talked over this decode: its result is
        // discarded, and no reason is recorded for it.
        if (p.cancelled || !cancelled.consume(id)) return ""
        if (!done || p.text == null) {
            lastFailure = AudioFallback.STT_DECODE_ABORTED
            return ""
        }
        val text = p.text.orEmpty()
        // Record why a finished stream came back empty, for the
        // caller's on-screen fallback reason (see [lastFailure]):
        // the :stt side's stage when it reported one, else the
        // genuine-empty stage.
        lastFailure = VoiceTurnRoute.reasonForReply(text, p.failure)
        return text
    }

    /** A streamed session failed before its finish could run (a part never reached :stt): the process was unreachable mid-stream, so the attempt stopped abnormally. */
    internal fun noteStreamFailure() {
        if (lastFailure == null) lastFailure = AudioFallback.STT_DECODE_ABORTED
    }

    /** Abandon stream [id] without a finish: the :stt side drops it whole. */
    internal fun streamAbort(id: Int) {
        val msg = Message.obtain(null, SttProtocol.MSG_CANCEL)
        msg.data = Bundle().apply { putIntArray(SttProtocol.KEY_IDS, intArrayOf(id)) }
        send(msg)
    }

    /**
     * Ask the :stt process to build the recogniser ahead of the first
     * note. A no-op while a model download holds the heavy-work gate,
     * or while the model isn't verified yet (verification is kicked
     * off; its completion calls back into GadgetService's preload).
     */
    fun preload(context: Context) {
        val ctx = context.applicationContext
        if (!SenseVoiceModel.present(ctx)) return
        if (!SenseVoiceModel.ensureVerification(ctx)) return
        if (HeavyWorkGate.isDownloadActive()) return
        if (!ensureBound(ctx)) return
        send(Message.obtain(null, SttProtocol.MSG_PRELOAD))
    }

    /** Ask the :stt process to release the resident recogniser. Fire and forget. */
    fun release() {
        send(Message.obtain(null, SttProtocol.MSG_RELEASE))
    }

    /**
     * GadgetService's onTrimMemory forwards here; true when the level
     * asks for the recogniser's release. (The :stt process also gets
     * its own onTrimMemory and releases directly; whichever lands
     * first wins, the other is a no-op.)
     */
    fun releaseForTrim(level: Int): Boolean {
        if (!SenseVoiceMemory.shouldReleaseForTrim(level)) return false
        release()
        return true
    }

    /**
     * The user started a new turn over a running decode: unblock the
     * waiting [transcribe] (its result will be discarded) and tell
     * the :stt process, so a still-queued decode is skipped there
     * too. A decode already running natively finishes in the
     * background of the :stt process; nothing waits for it.
     */
    fun cancelCurrent() {
        val ids = pending.keys.toList()
        if (ids.isEmpty()) return
        for (id in ids) {
            cancelled.mark(id)
            pending.remove(id)?.latch?.countDown()
        }
        val msg = Message.obtain(null, SttProtocol.MSG_CANCEL)
        msg.data = Bundle().apply { putIntArray(SttProtocol.KEY_IDS, ids.toIntArray()) }
        send(msg)
    }

    /**
     * One transcription request to the :stt process, as a
     * [TranscriptOutcome] — not a bare string — so the caller can
     * tell a process failure (worth one rebind-and-retry) from a
     * reply that arrived (the decode's answer, even when blank)
     * and from a turn the user talked over (discarded).
     */
    private fun requestTranscript(ctx: Context, id: Int, staged: Staged, frameRms: DoubleArray): TranscriptOutcome {
        if (!ensureBound(ctx)) return TranscriptOutcome.BindFailed
        val p = Pending()
        pending[id] = p
        val sent = sendOrRebind(ctx) {
            Message.obtain(null, SttProtocol.MSG_TRANSCRIBE).also { msg ->
                msg.data = Bundle().apply {
                    putInt(SttProtocol.KEY_ID, id)
                    putDoubleArray(SttProtocol.KEY_FRAME_RMS, frameRms)
                    staged.fill(this)
                }
                msg.replyTo = replies
            }
        }
        if (!sent) {
            pending.remove(id)
            return TranscriptOutcome.SendFailed
        }
        val done = p.latch.await(TRANSCRIBE_WAIT_MS, TimeUnit.MILLISECONDS)
        pending.remove(id)
        // The user talked over this decode: its result is
        // discarded, whatever the reply said (or would have said).
        if (p.cancelled || !cancelled.consume(id)) return TranscriptOutcome.Cancelled
        // No reply: the wait timed out, or the process died
        // mid-request and the disconnect failed the pending.
        if (!done || p.text == null) return TranscriptOutcome.NoReply
        return TranscriptOutcome.Replied(p.text.orEmpty(), p.failure)
    }

    /**
     * Send a request message, with ONE rebind retry (round-8
     * lightweighting): the :stt process now exits after a long
     * idle (see [SttIdleExit]), and a request whose send lands in
     * the shutdown window — or just after an OS reclaim the
     * disconnect callback hasn't delivered yet — would otherwise
     * fail a note that a fresh process could have served. The
     * stale handle is dropped, the binding re-established (which
     * restarts the process), and a freshly built message sent.
     * A second failure is final: the note falls back to audio,
     * as always.
     */
    private fun sendOrRebind(ctx: Context, build: () -> Message): Boolean {
        if (send(build())) return true
        dropBinding()
        if (!ensureBound(ctx)) return false
        return send(build())
    }

    /** Forget the current binding handle (it proved dead); the next [ensureBound] rebinds. */
    private fun dropBinding() {
        remote = null
        bound = false
    }

    /** Bind to [SttService] if not bound; wait briefly for the connection. True when ready. */
    private fun ensureBound(ctx: Context): Boolean {
        // The :stt process exists to hold the recogniser; with no
        // usable model on the device there is nothing it could ever
        // do, so it is never started at all (round-5 lightweighting).
        // Every caller already gated on the model before reaching
        // here — this makes the invariant hold at the one place the
        // binding actually happens.
        if (!SttBindPolicy.mayBind(SenseVoiceModel.usable(ctx))) return false
        if (bound && remote != null) return true
        synchronized(this) {
            if (bound && remote != null) return true
            appContext = ctx
            if (connectLatch == null || connectLatch!!.count == 0L) connectLatch = CountDownLatch(1)
            val latch = connectLatch!!
            val ok = runCatching {
                ctx.bindService(Intent(ctx, SttService::class.java), connection, Context.BIND_AUTO_CREATE)
            }.getOrDefault(false)
            if (!ok) return false
            latch.await(BIND_WAIT_MS, TimeUnit.MILLISECONDS)
        }
        return bound && remote != null
    }

    private fun send(msg: Message): Boolean {
        val r = remote ?: return false
        return runCatching { r.send(msg); true }.getOrDefault(false)
    }

    private fun failAllPending() {
        val all = pending.values.toList()
        pending.clear()
        all.forEach { it.latch.countDown() }
    }

    /** True only when available memory is critically low (see [SenseVoiceMemory.CRITICAL_AVAILABLE_BYTES]). */
    private fun memoryCritical(context: Context): Boolean {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return SenseVoiceMemory.shouldFallback(info.availMem, info.lowMemory)
    }
}

/**
 * Whether the :stt process may be started at all (round-5
 * lightweighting): only with a usable SenseVoice model on the
 * device. Kept as a named, unit-tested decision because the binding
 * has several callers (one-shot, streamed, preload) and the rule —
 * no model, no process, ever — must hold for all of them at once.
 */
object SttBindPolicy {
    fun mayBind(modelUsable: Boolean): Boolean = modelUsable
}

/**
 * One streamed transcription (see [SenseVoice.openStream]): the
 * note's sealed segments are offered as they are recorded
 * ([offer]), so by the time recording stops, everything but the
 * tail has already been decoded in the :stt process; [finish]
 * sends only the tail and waits for the joined text.
 *
 * The session also keeps every segment it was offered, so the
 * caller can reassemble the complete note ([fullPcm]) for the
 * audio fallback — the segments were drained out of the recorder,
 * and a failed transcription must still be able to send the whole
 * note as audio, exactly as the one-shot path does.
 *
 * A session is single-use and confined to the voice-turn flow:
 * [offer] from the recorder's worker thread, [finish]/[abort]
 * from the turn's background job. [finish] and [abort] each end
 * the heavy-work gate claim the session opened with; calling
 * neither leaks the claim, so the caller must always call one.
 */
class StreamSession internal constructor(
    private val ctx: Context,
    val id: Int,
) {
    private val segments = mutableListOf<ByteArray>()
    private var seq = 0
    private var closed = false

    @Volatile
    private var broken = false

    /** A sealed segment of the note being recorded: forwarded to the :stt process at once. */
    fun offer(segment: ByteArray) {
        if (closed || segment.isEmpty()) return
        synchronized(segments) { segments.add(segment) }
        if (!SenseVoice.streamPart(ctx, id, seq++, segment)) broken = true
    }

    /** The complete note — every offered segment plus the [tail] the recorder returned at stop. */
    fun fullPcm(tail: ByteArray): ByteArray {
        val all = synchronized(segments) { segments.toList() }
        if (all.isEmpty()) return tail
        // Copy audit (round-8 lightweighting): the common shapes
        // need no reassembly copy at all — one segment and an
        // empty tail IS the note; an empty segment list with a
        // tail returned above. Only a genuinely multi-part note
        // pays for the joined array the audio fallback requires.
        if (all.size == 1 && tail.isEmpty()) return all[0]
        var size = tail.size
        for (s in all) size += s.size
        val out = ByteArray(size)
        var pos = 0
        for (s in all) {
            System.arraycopy(s, 0, out, pos, s.size)
            pos += s.size
        }
        System.arraycopy(tail, 0, out, pos, tail.size)
        return out
    }

    /**
     * Send the tail and wait for the transcript; "" on any failure
     * (a part that couldn't be sent, a dead :stt process, a
     * timeout) — the caller sends [fullPcm] as audio. Ends the
     * session's gate claim either way.
     */
    fun finish(tail: ByteArray): String {
        if (closed) return ""
        closed = true
        try {
            if (broken) {
                SenseVoice.noteStreamFailure()
                return ""
            }
            return SenseVoice.streamFinish(ctx, id, tail)
        } finally {
            HeavyWorkGate.endTranscription()
        }
    }

    /** Abandon the stream (the note was discarded — nobody spoke). Ends the gate claim. */
    fun abort() {
        if (closed) return
        closed = true
        try {
            SenseVoice.streamAbort(id)
        } finally {
            HeavyWorkGate.endTranscription()
        }
    }
}
