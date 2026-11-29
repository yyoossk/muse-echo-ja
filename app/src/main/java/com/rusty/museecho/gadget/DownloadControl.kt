package com.rusty.museecho.gadget

import java.util.concurrent.atomic.AtomicBoolean
import okhttp3.Call

/** Thrown inside a model download when the user cancelled it. */
class DownloadCancelledException : Exception("cancelled")

/**
 * The cancel handle for one in-flight model download ([WakeModel] /
 * [TtsModel]). The UI keeps the instance it started the download with and
 * calls [cancel]; the download attaches each OkHttp [Call] it makes, so
 * cancelling closes the socket mid-transfer instead of just hiding the
 * progress bar. The download also checks [isCancelled] between chunks and
 * zip entries, and reports [CANCELLED_MESSAGE] as its result.
 */
class DownloadControl {
    @Volatile private var call: Call? = null
    private val cancelled = AtomicBoolean(false)

    val isCancelled: Boolean get() = cancelled.get()

    /** Called by the download as each HTTP call starts. */
    fun attach(call: Call) {
        this.call = call
        if (cancelled.get()) call.cancel()
    }

    /** Called by the download when a call finishes, so a later [cancel]
     * doesn't hit a recycled handle. */
    fun detach(call: Call) {
        if (this.call === call) this.call = null
    }

    fun cancel() {
        cancelled.set(true)
        call?.cancel()
    }

    companion object {
        /** What a cancelled download returns (and the UI shows). */
        const val CANCELLED_MESSAGE = "ダウンロードを中止しました"
    }
}
