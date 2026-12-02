package com.rusty.museecho.gadget

import java.util.concurrent.atomic.AtomicBoolean
import okhttp3.Call

/** Thrown inside a model download when the user cancelled it. */
class DownloadCancelledException : Exception("cancelled")

/**
 * The cancel handle for one in-flight model download ([WakeModel]).
 * The UI keeps the instance it started the download with and
 * calls [cancel]; the download attaches each OkHttp [Call] it makes, so
 * cancelling closes the socket mid-transfer instead of just hiding the
 * progress bar. The download also checks [isCancelled] between chunks and
 * zip entries, and reports [CANCELLED_MESSAGE] as its result.
 */
class DownloadControl {
    // A download can have several calls in flight at once (the
    // SenseVoice model's parallel segments, round-3 lightweighting);
    // cancelling must close every socket, so the handle is a set.
    private val calls = java.util.Collections.synchronizedSet(mutableSetOf<Call>())
    private val cancelled = AtomicBoolean(false)

    val isCancelled: Boolean get() = cancelled.get()

    /** Called by the download as each HTTP call starts. */
    fun attach(call: Call) {
        calls.add(call)
        if (cancelled.get()) call.cancel()
    }

    /** Called by the download when a call finishes, so a later [cancel]
     * doesn't hit a recycled handle. */
    fun detach(call: Call) {
        calls.remove(call)
    }

    fun cancel() {
        cancelled.set(true)
        synchronized(calls) { calls.toList() }.forEach { it.cancel() }
    }

    companion object {
        /** What a cancelled download returns (and the UI shows). */
        const val CANCELLED_MESSAGE = "ダウンロードを中止しました"
    }
}
