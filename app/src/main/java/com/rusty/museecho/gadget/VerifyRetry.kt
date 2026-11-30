package com.rusty.museecho.gadget

/**
 * One automatic second chance for a model download whose *verification*
 * failed — the bytes that arrived aren't the bytes that were promised
 * (SHA-256 / size mismatch, a zip that isn't a model). That is exactly
 * the failure a fresh download can fix, so the downloaders retry once
 * from scratch before bothering the user. Anything else (HTTP errors,
 * no space, a cancel) is returned at once: retrying those in a loop
 * would just fail slower. A second verification failure is final.
 */
object VerifyRetry {
    /** Message fragments the downloaders use for "what arrived is wrong". */
    private val MARKERS = listOf("検証に失敗しました", "モデルの zip が不正でした", "必要なフォルダ")

    fun isVerificationFailure(message: String?): Boolean =
        message != null && MARKERS.any { message.contains(it) }

    /** Retry only on the first attempt ([attempt] is 0-based). */
    fun shouldRetry(message: String?, attempt: Int): Boolean =
        attempt == 0 && isVerificationFailure(message)
}
