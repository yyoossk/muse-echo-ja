package com.rusty.museecho.gadget

import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * The one shared HTTP client (round-6 lightweighting).
 *
 * Sixteen call sites used to build their own [OkHttpClient], and
 * every client owns a connection pool, a dispatcher and its
 * threads — so the app kept a pool per feature and almost never
 * reused a connection across features (weather then news then a
 * cover fetch each paid their own handshake). All of them now
 * derive from [base] via [client]: `newBuilder()` shares the base's
 * pool, dispatcher and thread pools, while each site keeps exactly
 * the timeouts it had. Sites that set more than timeouts (the
 * link's WebSocket ping interval and read timeout) set them on
 * their derived builder exactly as before.
 */
object SharedHttp {

    /** The shared base: default timeouts, the pool and dispatcher everyone derives from. */
    val base: OkHttpClient = OkHttpClient.Builder().build()

    /**
     * A client sharing [base]'s pool and dispatcher, with the
     * caller's own timeouts (seconds; null keeps the default).
     */
    fun client(
        connectSeconds: Long? = null,
        readSeconds: Long? = null,
        writeSeconds: Long? = null,
        callSeconds: Long? = null,
    ): OkHttpClient {
        val b = base.newBuilder()
        if (connectSeconds != null) b.connectTimeout(connectSeconds, TimeUnit.SECONDS)
        if (readSeconds != null) b.readTimeout(readSeconds, TimeUnit.SECONDS)
        if (writeSeconds != null) b.writeTimeout(writeSeconds, TimeUnit.SECONDS)
        if (callSeconds != null) b.callTimeout(callSeconds, TimeUnit.SECONDS)
        return b.build()
    }
}
