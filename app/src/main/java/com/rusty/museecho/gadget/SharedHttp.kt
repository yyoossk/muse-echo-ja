package com.rusty.museecho.gadget

import java.io.File
import java.util.concurrent.TimeUnit
import okhttp3.Cache
import okhttp3.CacheControl
import okhttp3.OkHttpClient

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
 *
 * Round-7 adds an OPT-IN bounded disk cache ([cachedClient]): a
 * 10 MB OkHttp [Cache] for the weather-type GETs — public,
 * cacheable responses whose freshness the servers' own cache
 * headers govern. It is deliberately NOT on [base] or [client]:
 * most call sites move per-request or token-bearing traffic, and
 * the GitHub updater's own ETag flow must stay exactly as it is.
 * Even on a cached client, a request carrying an Authorization
 * header or a token-ish query parameter is forced no-store by an
 * interceptor, so nothing credentialed is ever written to disk.
 */
object SharedHttp {

    /**
     * How long the shared pool holds an idle connection (round-8
     * lightweighting, see [HostWarmer]): OkHttp's default is 5
     * minutes, just short of the hub's 5-minute poll and well
     * short of the weather cadence — the periodic hosts kept
     * paying a fresh TCP+TLS handshake. Ten minutes bridges the
     * periodic gaps; the pool's connection COUNT stays the
     * default (5 idle), so the extra warmth costs no sockets in
     * the steady state beyond the ones already open.
     */
    const val KEEP_ALIVE_MINUTES = 10L

    /** The shared base: default timeouts, the pool and dispatcher everyone derives from. */
    val base: OkHttpClient = OkHttpClient.Builder()
        .connectionPool(
            okhttp3.ConnectionPool(
                5,
                KEEP_ALIVE_MINUTES,
                java.util.concurrent.TimeUnit.MINUTES,
            ),
        )
        .build()

    /** The disk-cache budget for [cachedClient]: weather payloads are kilobytes; 10 MB is generous. */
    const val DISK_CACHE_BYTES = 10L * 1024 * 1024

    /** Where [cachedClient] puts its cache; installed once by the service at startup. */
    @Volatile
    private var cacheDir: File? = null

    /** Install the disk-cache directory (the app cache's http-cache folder). Idempotent. */
    fun installCacheDir(dir: File) {
        cacheDir = dir
    }

    /** True when the request's headers or query mark it as carrying a per-request token. */
    fun carriesToken(headerNames: Collection<String>, queryParameterNames: Collection<String>): Boolean =
        headerNames.any { it.equals("Authorization", ignoreCase = true) } ||
            queryParameterNames.any { it.contains("token", ignoreCase = true) }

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

    /**
     * A [client] with the bounded disk cache attached (see the
     * class doc): for weather/news-type GET call sites only. When
     * no cache directory has been installed this is exactly
     * [client] — the cache is an optimisation, never a dependency.
     * Cache headers are honoured by OkHttp's cache itself (fresh
     * responses are served from disk, stale ones revalidate).
     */
    fun cachedClient(
        connectSeconds: Long? = null,
        readSeconds: Long? = null,
        writeSeconds: Long? = null,
        callSeconds: Long? = null,
    ): OkHttpClient {
        val dir = cacheDir ?: return client(connectSeconds, readSeconds, writeSeconds, callSeconds)
        val b = base.newBuilder()
        if (connectSeconds != null) b.connectTimeout(connectSeconds, TimeUnit.SECONDS)
        if (readSeconds != null) b.readTimeout(readSeconds, TimeUnit.SECONDS)
        if (writeSeconds != null) b.writeTimeout(writeSeconds, TimeUnit.SECONDS)
        if (callSeconds != null) b.callTimeout(callSeconds, TimeUnit.SECONDS)
        b.cache(Cache(dir, DISK_CACHE_BYTES))
        // Token-bearing requests bypass the disk cache entirely:
        // no-store on the request keeps its response off disk.
        b.addInterceptor { chain ->
            val req = chain.request()
            if (carriesToken(req.headers.names(), req.url.queryParameterNames)) {
                chain.proceed(
                    req.newBuilder()
                        .cacheControl(CacheControl.Builder().noStore().build())
                        .build(),
                )
            } else {
                chain.proceed(req)
            }
        }
        return b.build()
    }
}
