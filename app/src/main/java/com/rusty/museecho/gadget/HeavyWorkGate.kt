package com.rusty.museecho.gadget

/**
 * Mutual exclusion between the two heavy jobs that must not fight
 * over a 1 GB device's CPU and memory (round-2 lightweighting): a
 * SenseVoice transcription decode, and the SenseVoice model download
 * (transfer + verification). Both live in the app's main process —
 * the decode is *requested* from here even though it runs in the
 * :stt process — so plain in-process state is enough.
 *
 * The design never loses a voice turn:
 *  - A transcription that finds a download holding the gate does not
 *    wait: [beginTranscription] fails and the caller sends the note
 *    as audio, exactly as it does for any other transcription skip.
 *  - A download that finds a transcription running waits for it
 *    ([isTranscriptionActive] polled by the download loop): a decode
 *    is seconds, a download is minutes, so the download is the one
 *    that can afford to queue.
 *
 * Pure and unit-tested.
 */
object HeavyWorkGate {
    private var downloadActive = false
    private var transcriptionActive = false

    /** Claim the download slot; false when a download already holds it. */
    @Synchronized
    fun beginDownload(): Boolean {
        if (downloadActive) return false
        downloadActive = true
        return true
    }

    @Synchronized
    fun endDownload() {
        downloadActive = false
    }

    /** Claim the transcription slot; false when a download (or another decode) holds the gate. */
    @Synchronized
    fun beginTranscription(): Boolean {
        if (downloadActive || transcriptionActive) return false
        transcriptionActive = true
        return true
    }

    @Synchronized
    fun endTranscription() {
        transcriptionActive = false
    }

    @Synchronized
    fun isDownloadActive(): Boolean = downloadActive

    @Synchronized
    fun isTranscriptionActive(): Boolean = transcriptionActive

    /** Test hook: forget both claims. */
    @Synchronized
    fun resetForTest() {
        downloadActive = false
        transcriptionActive = false
    }
}
