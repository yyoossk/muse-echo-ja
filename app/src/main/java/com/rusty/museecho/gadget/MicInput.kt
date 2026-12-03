package com.rusty.museecho.gadget

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder

/**
 * Opening the microphone without depending on one audio source.
 *
 * Both listeners used to open [AudioRecord] with only
 * [MediaRecorder.AudioSource.VOICE_RECOGNITION]. On some audio HALs (the
 * Echo Show 5's MTK/Lineage stack) that source either refuses to
 * initialise or initialises but delivers a stream of exact digital zeros,
 * which silently killed wake-word listening and voice notes alike.
 *
 * The fix: try the sources in a fixed order — voice recognition first
 * (it is the best-tuned path where it works), then the plain microphone,
 * then the platform default — skip the ones that won't initialise, and
 * let [DeadInputDetector] catch the ones that initialise but stay dead.
 * The first source that delivers real (non-zero) input is remembered by
 * the caller and tried first next time.
 *
 * The ordering and the dead-input decision are pure logic so they can be
 * unit-tested; only [tryOpen]/[openFrom] touch the platform.
 *
 * Round-11 audit (wake-path power saving): AudioRecord has NO
 * performance-mode API in the public SDK — PERFORMANCE_MODE_* and
 * Builder.setPerformanceMode exist only on AudioTrack (playback),
 * verified against the API 36 android.jar (javap: AudioRecord and
 * AudioRecord.Builder expose neither). So the wake listener cannot
 * request PERFORMANCE_MODE_POWER_SAVING; it stays on the plain
 * constructor open, exactly as before. (The low-power lever the
 * wake path does have is its small buffer and 100 ms reads.)
 */
object MicInput {
    /** The sources to try, best first. Values are [MediaRecorder.AudioSource]. */
    val SOURCES: List<Int> = listOf(
        MediaRecorder.AudioSource.VOICE_RECOGNITION,
        MediaRecorder.AudioSource.MIC,
        MediaRecorder.AudioSource.DEFAULT,
    )

    /** Human-readable (Japanese) name of a source, for the log. */
    fun sourceName(source: Int): String = when (source) {
        MediaRecorder.AudioSource.VOICE_RECOGNITION -> "音声認識"
        MediaRecorder.AudioSource.MIC -> "マイク"
        MediaRecorder.AudioSource.DEFAULT -> "既定"
        else -> "音源 $source"
    }

    /**
     * The order to try sources in: the remembered working [preferred]
     * source first, then the rest in canonical order. A [preferred] value
     * that isn't one of [SOURCES] (stale or corrupt) is ignored.
     */
    fun order(preferred: Int?): List<Int> =
        if (preferred != null && preferred in SOURCES) listOf(preferred) + SOURCES.filter { it != preferred }
        else SOURCES

    /** True when the first [n] bytes of [pcm] are all exactly zero. */
    fun isAllZero(pcm: ByteArray, n: Int): Boolean {
        for (i in 0 until minOf(n, pcm.size)) if (pcm[i] != 0.toByte()) return false
        return true
    }

    /** An opened microphone: the record, which source it is, and its index in the tried order. */
    class Opened(val record: AudioRecord, val source: Int, val index: Int)

    /**
     * Open the microphone at [rate] Hz mono PCM16, trying the sources of
     * [order] starting at [startIndex] (wrapping around). Sources that
     * throw or don't reach STATE_INITIALIZED are skipped and logged.
     * Returns null when no source could be opened at all.
     */
    @SuppressLint("MissingPermission") // the caller checks RECORD_AUDIO
    fun openFrom(
        order: List<Int>,
        startIndex: Int,
        rate: Int,
        bufferSize: Int,
        log: (String) -> Unit,
    ): Opened? {
        if (order.isEmpty()) return null
        for (k in order.indices) {
            val index = (startIndex + k) % order.size
            val source = order[index]
            val record = tryOpen(source, rate, bufferSize, log) ?: continue
            log("マイクを開きました（音源： ${sourceName(source)}）")
            return Opened(record, source, index)
        }
        return null
    }

    /** Open with the remembered [preferred] source first (see [order]). */
    fun open(rate: Int, bufferSize: Int, preferred: Int?, log: (String) -> Unit): Opened? =
        openFrom(order(preferred), 0, rate, bufferSize, log)

    /** One source, opened and initialised (not yet recording), or null with the reason logged. */
    @SuppressLint("MissingPermission") // the caller checks RECORD_AUDIO
    fun tryOpen(source: Int, rate: Int, bufferSize: Int, log: (String) -> Unit): AudioRecord? {
        val record = try {
            AudioRecord(source, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufferSize)
        } catch (e: Exception) {
            log("マイクを開けませんでした（音源： ${sourceName(source)}）： ${e.message}")
            return null
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            log("マイクを初期化できませんでした（音源： ${sourceName(source)}）")
            record.release()
            return null
        }
        return record
    }
}

/**
 * Decides that an opened microphone path is dead: every chunk so far in
 * the current all-zero run is exactly zero bytes.
 *
 * A working microphone in a silent room still produces non-zero ADC
 * noise, so only an unbroken run of exact zeros counts — merely quiet
 * input never triggers a switch. Right after opening, [INITIAL_WINDOW_MS]
 * of zeros is enough (a dead path is obvious quickly, and the listener
 * shouldn't sit deaf); once the path has delivered real input, a later
 * dead stretch needs [LATER_WINDOW_MS] before it counts.
 *
 * Fires exactly once per [reset]; the caller reopens (with the next
 * source) and resets for the new path.
 */
class DeadInputDetector(
    private val initialWindowMs: Long = INITIAL_WINDOW_MS,
    private val laterWindowMs: Long = LATER_WINDOW_MS,
) {
    private var zeroRunStartMs: Long? = null
    private var heardNonZero = false
    private var fired = false

    /** A new path was opened at [nowMs]; the zero run is measured from there. */
    fun reset(nowMs: Long) {
        zeroRunStartMs = nowMs
        heardNonZero = false
        fired = false
    }

    /**
     * Feed one chunk ([allZero] = every byte was zero) read at [nowMs].
     * Returns true once, when the path is judged dead.
     */
    fun onChunk(allZero: Boolean, nowMs: Long): Boolean {
        if (fired) return false
        if (!allZero) {
            heardNonZero = true
            zeroRunStartMs = null
            return false
        }
        val start = zeroRunStartMs ?: nowMs.also { zeroRunStartMs = it }
        val window = if (heardNonZero) laterWindowMs else initialWindowMs
        if (nowMs - start >= window) {
            fired = true
            return true
        }
        return false
    }

    companion object {
        const val INITIAL_WINDOW_MS = 3_000L
        const val LATER_WINDOW_MS = 5_000L
    }
}
