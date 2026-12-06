package com.rusty.museecho.gadget

/**
 * The wire shape of the transcription process split (round-2
 * lightweighting): decoding runs in a separate ":stt" process
 * ([SttService]) so a decode stall or OOM there cannot weigh down —
 * or take down — the main app process. The main process sends the
 * (already silence-trimmed) PCM out of band, because a long note is
 * megabytes and Binder transactions are not: as a shared-memory
 * region on API 27+ (round 4), else as a cache file whose path
 * crosses; a request id is all else that crosses, and the
 * transcript text is all that comes back.
 *
 * The constants and the cancellation bookkeeping are pure and
 * unit-tested; the Messenger plumbing lives in [SenseVoice] (client)
 * and [SttService] (server), one [CancelTracker] each: the client
 * marks a request cancelled when the user starts a new turn over it
 * (its late result is then discarded), the service marks it so a
 * still-queued decode is skipped. A decode already running natively
 * cannot be interrupted — sherpa-onnx has no cancel — so cancellation
 * means "the result will be thrown away", never a lost turn.
 */
object SttProtocol {
    const val MSG_TRANSCRIBE = 1
    const val MSG_PRELOAD = 2
    const val MSG_RELEASE = 3
    const val MSG_CANCEL = 4
    const val MSG_RESULT = 5

    /**
     * Streamed transcription (round-3 lightweighting): a long note's
     * sealed head is decoded while recording continues. The client
     * sends one [MSG_STREAM_PART] per sealed segment (each with its
     * own cache file, same as [MSG_TRANSCRIBE]), then one
     * [MSG_STREAM_FINISH] whose file — when present — holds the
     * note's remaining tail; the service decodes the parts in
     * arrival order on its single decode thread and answers the
     * FINISH with one [MSG_RESULT] carrying the joined text.
     * [MSG_CANCEL] drops a stream whole, exactly like a one-shot
     * request.
     */
    const val MSG_STREAM_PART = 6
    const val MSG_STREAM_FINISH = 7

    const val KEY_ID = "id"
    const val KEY_PATH = "path"
    const val KEY_IDS = "ids"
    const val KEY_TEXT = "text"

    /**
     * The audio itself, as an android.os.SharedMemory parcelable
     * (round-4 lightweighting): on API 27+ the note's PCM rides a
     * shared-memory region instead of a cache file — no flash write,
     * no file to clean up. [KEY_PATH] remains the fallback for older
     * devices and for any failure setting the region up; a message
     * carries one or the other, never both.
     */
    const val KEY_SHM = "shm"

    /**
     * The payload's true length inside [KEY_SHM]'s region
     * (round-10 lightweighting): staging regions are pooled and
     * reused, so a region may be larger than the note it carries;
     * the service reads exactly this many bytes. Absent (an older
     * client), the service reads the whole region, as before.
     */
    const val KEY_LENGTH = "length"

    /**
     * The one-shot request's per-frame energy map (round-8
     * lightweighting, see [AudioPrep]): the main process computed
     * it in the same pass that trimmed the note, and the :stt side
     * uses it for chunk splitting instead of scanning the audio
     * again. Additive: older builds ignore it, and a request
     * without it (streamed parts never carry one — each segment is
     * small and pre-trimmed) is decoded exactly as before.
     */
    const val KEY_FRAME_RMS = "frame_rms"

    /**
     * Why a reply carried no text (see [SttService.replyResult]):
     * the client maps these codes to [AudioFallback] reasons, so
     * the on-screen line names the stage that failed instead of
     * the old single generic line. Only the stages the client
     * cannot see for itself ride here — a bind failure, a dead
     * process or a timeout never produce a reply at all, so the
     * client records those directly. Additive: an absent key reads
     * as [SttFailure.NONE], exactly as before.
     */
    const val KEY_FAILURE = "failure"

    /** Cache-file name prefix for the PCM handed to the :stt process. */
    const val FILE_PREFIX = "stt-note-"
    const val FILE_SUFFIX = ".pcm"
}

/**
 * Why a :stt decode produced no text, as reported by the :stt
 * process in a [SttProtocol.MSG_RESULT] reply (see
 * [SttProtocol.KEY_FAILURE]). The client maps these to
 * [AudioFallback] reasons; [NONE] means the decode ran and
 * genuinely produced nothing (or the reply carries text).
 */
object SttFailure {
    /** No failure to report: the decode ran (or the reply carries text). */
    const val NONE = 0

    /** The recogniser could not be built in :stt (model files missing, or the native load failed). */
    const val MODEL_LOAD_FAILED = 1

    /** The :stt-side memory gate skipped the decode (critically low memory). */
    const val MEMORY_CRITICAL = 2

    /** The decode itself threw, or the audio never reached the service. */
    const val DECODE_FAILED = 3
}

/**
 * A bounded set of cancelled request ids. [consume] answers "may this
 * result still be delivered?" and forgets the id either way, so a
 * late result for a cancelled request is dropped exactly once and
 * the set cannot grow without bound.
 */
class CancelTracker(private val capacity: Int = 64) {
    private val ids = ArrayDeque<Int>()

    @Synchronized
    fun mark(id: Int) {
        if (id in ids) return
        ids.addLast(id)
        while (ids.size > capacity) ids.removeFirst()
    }

    /** True when [id] was never cancelled; a cancelled id is consumed (forgotten) by the check. */
    @Synchronized
    fun consume(id: Int): Boolean = !ids.remove(id)

    @Synchronized
    fun isCancelled(id: Int): Boolean = id in ids

    @Synchronized
    fun size(): Int = ids.size
}
