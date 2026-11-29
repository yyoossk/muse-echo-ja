package com.rusty.museecho.gadget

import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import okio.Timeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The cancel handle behind the model downloads' 中止 button. */
class DownloadControlTest {

    /** A Call that only records whether cancel() reached it. */
    private class FakeCall : Call {
        var cancelCount = 0
        override fun request(): Request = Request.Builder().url("https://example.invalid/").build()
        override fun execute(): Response = throw UnsupportedOperationException()
        override fun enqueue(responseCallback: Callback) = throw UnsupportedOperationException()
        override fun cancel() {
            cancelCount++
        }
        override fun isExecuted(): Boolean = false
        override fun isCanceled(): Boolean = cancelCount > 0
        override fun timeout(): Timeout = Timeout.NONE
        override fun clone(): Call = FakeCall()
    }

    @Test
    fun startsUncancelled() {
        assertFalse(DownloadControl().isCancelled)
    }

    @Test
    fun cancelCancelsTheAttachedCall() {
        val control = DownloadControl()
        val call = FakeCall()
        control.attach(call)
        control.cancel()
        assertTrue(control.isCancelled)
        assertEquals(1, call.cancelCount)
    }

    @Test
    fun attachAfterCancelCancelsImmediately() {
        val control = DownloadControl()
        control.cancel()
        val call = FakeCall()
        control.attach(call)
        assertEquals(1, call.cancelCount)
    }

    @Test
    fun detachedCallIsLeftAlone() {
        val control = DownloadControl()
        val call = FakeCall()
        control.attach(call)
        control.detach(call)
        control.cancel()
        assertTrue(control.isCancelled)
        assertEquals(0, call.cancelCount)
    }

    @Test
    fun cancelledMessageIsJapanese() {
        assertEquals("ダウンロードを中止しました", DownloadControl.CANCELLED_MESSAGE)
    }
}
