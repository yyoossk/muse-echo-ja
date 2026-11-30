package com.rusty.museecho.gadget

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VerifyRetryTest {
    @Test
    fun verificationFailuresAreRecognised() {
        // TtsModel's SHA-256 / size verdicts.
        assertTrue(VerifyRetry.isVerificationFailure("ダウンロードしたファイルの検証に失敗しました（内容が一致しませんでした）"))
        assertTrue(VerifyRetry.isVerificationFailure("ダウンロードしたファイルの検証に失敗しました（大きさが一致しませんでした）"))
        // WakeModel's corrupt-zip verdicts.
        assertTrue(VerifyRetry.isVerificationFailure("モデルの zip が不正でした"))
        assertTrue(VerifyRetry.isVerificationFailure("モデルの zip に必要なフォルダ（am / graph）がありませんでした"))
    }

    @Test
    fun otherFailuresAreNotVerificationFailures() {
        assertFalse(VerifyRetry.isVerificationFailure("ダウンロードに失敗しました（HTTP 404）"))
        assertFalse(VerifyRetry.isVerificationFailure("ダウンロードに失敗しました： 通信エラー"))
        assertFalse(VerifyRetry.isVerificationFailure(DownloadControl.CANCELLED_MESSAGE))
        assertFalse(VerifyRetry.isVerificationFailure(null))
    }

    @Test
    fun retriesOnlyOnce() {
        val msg = "ダウンロードしたファイルの検証に失敗しました（内容が一致しませんでした）"
        assertTrue(VerifyRetry.shouldRetry(msg, attempt = 0))
        assertFalse(VerifyRetry.shouldRetry(msg, attempt = 1))
        assertFalse(VerifyRetry.shouldRetry("ダウンロードに失敗しました（HTTP 500）", attempt = 0))
    }
}
