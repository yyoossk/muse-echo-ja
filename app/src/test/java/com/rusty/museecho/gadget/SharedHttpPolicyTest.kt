package com.rusty.museecho.gadget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * The shared HTTP caps (round-10 lightweighting): the dispatcher's
 * concurrency cap (with the low-RAM per-host tightening), and the
 * disk cache's 7-day max-age cap.
 */
class SharedHttpPolicyTest {

    // -- Concurrency --------------------------------------------------------

    @Test
    fun baseDispatcherIsCappedAtTwo() {
        assertEquals(2, HttpConcurrency.MAX_REQUESTS)
        assertEquals(HttpConcurrency.MAX_REQUESTS, SharedHttp.base.dispatcher.maxRequests)
        assertEquals(2, SharedHttp.base.dispatcher.maxRequestsPerHost)
    }

    @Test
    fun derivedClientsShareTheCappedDispatcher() {
        val a = SharedHttp.client(connectSeconds = 5)
        assertSame(SharedHttp.base.dispatcher, a.dispatcher)
        assertSame(SharedHttp.base.connectionPool, a.connectionPool)
    }

    @Test
    fun lowRamTightensPerHostToOne() {
        assertEquals(1, HttpConcurrency.maxRequestsPerHost(lowRamDevice = true))
        assertEquals(2, HttpConcurrency.maxRequestsPerHost(lowRamDevice = false))
        SharedHttp.configureForDevice(lowRamDevice = true)
        try {
            assertEquals(1, SharedHttp.base.dispatcher.maxRequestsPerHost)
            assertEquals(2, SharedHttp.base.dispatcher.maxRequests)
        } finally {
            SharedHttp.configureForDevice(lowRamDevice = false)
        }
    }

    // -- Cache age cap ------------------------------------------------------

    @Test
    fun maxAgeBeyondAWeekIsCapped() {
        val cap = HttpCachePolicy.MAX_AGE_SECONDS
        assertEquals(7L * 24 * 3600, cap)
        assertEquals(
            "public, max-age=$cap",
            HttpCachePolicy.cappedHeader("public, max-age=31536000"),
        )
        assertEquals(
            "max-age=$cap, must-revalidate",
            HttpCachePolicy.cappedHeader("max-age=99999999, must-revalidate"),
        )
    }

    @Test
    fun maxAgeWithinAWeekIsUntouched() {
        assertEquals("public, max-age=3600", HttpCachePolicy.cappedHeader("public, max-age=3600"))
        val atCap = "max-age=${HttpCachePolicy.MAX_AGE_SECONDS}"
        assertEquals(atCap, HttpCachePolicy.cappedHeader(atCap))
    }

    @Test
    fun noStoreAndMissingHeadersAreUntouched() {
        assertEquals("no-store", HttpCachePolicy.cappedHeader("no-store"))
        assertEquals("no-cache, max-age=31536000", HttpCachePolicy.cappedHeader("no-cache, max-age=31536000"))
        assertNull(HttpCachePolicy.cappedHeader(null))
        assertEquals("public", HttpCachePolicy.cappedHeader("public"))
    }
}
