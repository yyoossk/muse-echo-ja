package com.rusty.museecho.gadget

import android.app.ActivityManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Message
import android.os.Messenger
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
 * path of a cache file holding the (already silence-trimmed) PCM —
 * audio is far too big for a Binder transaction — and are worked
 * strictly one at a time on this service's single decode thread:
 * there is one recogniser, and a second would double the model.
 *
 * The idle release lives here too (a per-minute ticker asking
 * [SenseVoiceEngine] whether the resident recogniser has sat unused
 * past [SenseVoiceMemory]'s bound for the current memory situation),
 * because the state it watches — the recogniser and its last use —
 * lives in this process.
 */
class SttService : Service() {
    private val thread = HandlerThread("stt-decode").apply { start() }
    private val cancelled = CancelTracker()

    /** In-flight streamed transcriptions (see [SttProtocol.MSG_STREAM_PART]). */
    private val streams = SttStreams()

    private val handler = object : Handler(thread.looper) {
        override fun handleMessage(msg: Message) {
            when (msg.what) {
                SttProtocol.MSG_TRANSCRIBE -> {
                    val id = msg.data.getInt(SttProtocol.KEY_ID, -1)
                    val path = msg.data.getString(SttProtocol.KEY_PATH)
                    val replyTo = msg.replyTo
                    var text = ""
                    if (path != null && !cancelled.isCancelled(id)) {
                        text = decodeFile(path)
                    } else if (path != null) {
                        runCatching { File(path).delete() }
                    }
                    replyResult(replyTo, id, text)
                }
                SttProtocol.MSG_STREAM_PART -> {
                    val id = msg.data.getInt(SttProtocol.KEY_ID, -1)
                    val path = msg.data.getString(SttProtocol.KEY_PATH)
                    if (id >= 0 && path != null) {
                        if (streams.isOpen(id) || (!cancelled.isCancelled(id) && streams.begin(id))) {
                            streams.addPart(id, decodeFile(path))
                        } else {
                            runCatching { File(path).delete() }
                        }
                    }
                }
                SttProtocol.MSG_STREAM_FINISH -> {
                    val id = msg.data.getInt(SttProtocol.KEY_ID, -1)
                    val path = msg.data.getString(SttProtocol.KEY_PATH)
                    val replyTo = msg.replyTo
                    var text: String? = null
                    if (id >= 0 && !cancelled.isCancelled(id)) {
                        val tail = if (path != null) decodeFile(path) else ""
                        text = streams.finish(id, tail)
                    } else if (path != null) {
                        runCatching { File(path).delete() }
                    }
                    // A stream that never opened (or was cancelled)
                    // finishes as a failed transcription: "" — the
                    // client sends the note as audio, as always.
                    replyResult(replyTo, id, text ?: "")
                }
                SttProtocol.MSG_PRELOAD -> runCatching { SenseVoiceEngine.preload(applicationContext) }
                SttProtocol.MSG_RELEASE -> SenseVoiceEngine.release()
                SttProtocol.MSG_CANCEL -> {
                    msg.data.getIntArray(SttProtocol.KEY_IDS)?.forEach {
                        cancelled.mark(it)
                        streams.cancel(it)
                    }
                }
            }
        }

        /** Decode the PCM in the cache file at [path], deleting it afterwards (the client's copy-out covers losses). */
        private fun decodeFile(path: String): String {
            val file = File(path)
            val text = runCatching {
                SenseVoiceEngine.transcribe(applicationContext, file.readBytes())
            }.getOrDefault("")
            runCatching { file.delete() }
            return text
        }

        private fun replyResult(replyTo: Messenger?, id: Int, text: String) {
            if (replyTo == null || id < 0) return
            val reply = Message.obtain(null, SttProtocol.MSG_RESULT)
            reply.data = Bundle().apply {
                putInt(SttProtocol.KEY_ID, id)
                putString(SttProtocol.KEY_TEXT, text)
            }
            runCatching { replyTo.send(reply) }
        }
    }

    private val messenger = Messenger(handler)

    /** Per-minute: release the recogniser after its idle bound (see the class doc). */
    private val idleTicker = object : Runnable {
        override fun run() {
            val am = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val avail = am?.let {
                val info = ActivityManager.MemoryInfo()
                it.getMemoryInfo(info)
                info.availMem
            } ?: Long.MAX_VALUE
            SenseVoiceEngine.releaseIfIdle(System.currentTimeMillis(), avail)
            handler.postDelayed(this, IDLE_TICK_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        handler.postDelayed(idleTicker, IDLE_TICK_MS)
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
    }
}
