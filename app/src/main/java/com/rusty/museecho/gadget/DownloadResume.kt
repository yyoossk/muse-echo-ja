package com.rusty.museecho.gadget

/**
 * The pure decisions behind resumable model downloads ([WakeModel] /
 * [TtsModel]): an interrupted attempt keeps its partial file, and the next
 * attempt asks the server for just the rest with a Range request. A server
 * that honours Range answers 206 and the partial grows; one that ignores
 * it answers 200 with the whole body, and that part simply starts over —
 * so a resume attempt is never worse than a fresh download. Kept separate
 * from the HTTP code so it can be unit-tested.
 */
object DownloadResume {
    /** The Range header value for a resume from [existingBytes], or null for a fresh download. */
    fun rangeHeader(existingBytes: Long): String? =
        if (existingBytes > 0) "bytes=$existingBytes-" else null

    /** True when [responseCode] means the body continues the kept partial file. */
    fun appends(responseCode: Int): Boolean = responseCode == 206

    /** The finished file's total size, given one response's content length. */
    fun totalBytes(contentLength: Long, existingBytes: Long, append: Boolean): Long =
        if (append) existingBytes + contentLength else contentLength

    /** Whether a kept partial can still grow into the finished file. */
    fun resumable(existingBytes: Long, expectedBytes: Long): Boolean =
        existingBytes > 0 && (expectedBytes <= 0 || existingBytes < expectedBytes)

    /**
     * The size of part [index] of a pack of [totalBytes] hosted split into
     * [partCount] parts of [partBytes] each; the last part takes the rest.
     */
    fun partSize(totalBytes: Long, partCount: Int, partBytes: Long, index: Int): Long =
        if (index < partCount - 1) partBytes else totalBytes - partBytes * (partCount - 1)
}
