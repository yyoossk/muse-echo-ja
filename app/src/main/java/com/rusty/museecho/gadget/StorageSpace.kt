package com.rusty.museecho.gadget

import android.os.StatFs
import java.io.File

/**
 * The pre-download free-space guard: model downloads are big (the built-in
 * voice pack is ~158 MB before it is even unpacked), and running out of
 * space mid-download used to surface as a generic failure after minutes of
 * waiting. Both model downloaders ask here first and stop with a clear
 * message instead.
 */
object StorageSpace {
    /**
     * What the wake-word model needs at the peak: the zip (~49 MB), the
     * unpacked model (~65 MB) and headroom for the staging copy that is
     * extracted before it replaces the installed model.
     */
    const val WAKE_MODEL_NEEDED_BYTES = 140_000_000L

    /**
     * What a built-in voice pack needs at the peak: the downloaded parts,
     * the reassembled zip and the extracted model coexist briefly, roughly
     * three times the zip.
     */
    fun ttsModelNeededBytes(voice: BuiltinVoice): Long = voice.zipBytes * 3

    /**
     * True when [freeBytes] can't cover what is still needed; bytes an
     * earlier interrupted attempt already downloaded count towards it.
     */
    fun insufficient(freeBytes: Long, neededBytes: Long, alreadyHaveBytes: Long = 0L): Boolean {
        val remaining = neededBytes - alreadyHaveBytes.coerceAtLeast(0L)
        if (remaining <= 0L) return false
        return freeBytes < remaining
    }

    /** Whole megabytes, rounded up so the warning never understates. */
    fun megaBytes(bytes: Long): Long = (bytes + 999_999L) / 1_000_000L

    fun shortageMessage(neededBytes: Long, freeBytes: Long): String =
        "空き容量が不足しています（約${megaBytes(neededBytes)}MB必要ですが、約${megaBytes(freeBytes)}MBしかありません）。不要なファイルを消してから、もう一度お試しください。"

    /** Free bytes on the volume holding [file]; unknown reads as plenty. */
    fun freeBytes(file: File): Long = runCatching {
        var f: File? = file
        while (f != null && !f.exists()) f = f.parentFile
        StatFs((f ?: file).absolutePath).availableBytes
    }.getOrDefault(Long.MAX_VALUE)
}
