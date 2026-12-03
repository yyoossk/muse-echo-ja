package com.rusty.museecho.gadget

import android.os.Process

/**
 * The app's own audio-path threads run at audio thread priority
 * (round-5 lightweighting). The SenseVoice decode already raised
 * its calling thread for the decode itself (see SenseVoiceEngine);
 * what was left at the default priority was everything around it —
 * the :stt process's dispatch thread between decodes, the recorder's
 * capture worker feeding the stream, and the wake listener's read
 * loop. On the Echo's four A53 cores those threads compete with the
 * UI thread exactly when a note is being captured or decoded, which
 * is when a dropped capture buffer or a late stream part costs the
 * most. [Process.THREAD_PRIORITY_AUDIO] is the platform's own
 * setting for threads that move audio; it does not preempt the UI,
 * it just stops the audio path from being the first thing starved.
 *
 * Best-effort by construction: a platform that refuses the change
 * leaves the thread at the default priority and nothing else moves.
 */
object AudioThreads {
    /** Raise the CALLING thread to audio priority. Call once, at the top of the thread's own body. */
    fun pinAudioPriority() {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) }
    }

    /**
     * Lower the CALLING thread to background priority (round-7
     * lightweighting): the counterpart of [pinAudioPriority] for a
     * worker that is about to sit idle — in the :stt process, the
     * decode thread between notes (see SttService). An idle thread
     * at audio priority still wins scheduling it doesn't need;
     * background priority gives the cycles back until the next
     * decode pins it again. Best-effort, like everything here.
     */
    fun lowerToBackground() {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) }
    }
}
