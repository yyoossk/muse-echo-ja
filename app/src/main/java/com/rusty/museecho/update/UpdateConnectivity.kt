package com.rusty.museecho.update

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build

/**
 * Whether an update check may run at all (round-9 lightweighting).
 *
 * The automatic check used to fire on any network state and let the
 * HTTP call fail: on a device whose Wi-Fi is associated but not
 * actually reaching the internet (a captive portal, a router with
 * no uplink) that is a doomed request plus a misleading failure.
 * Now the check only attempts on a VALIDATED network — the
 * platform's own statement that the network reaches the internet —
 * and otherwise waits for one to appear ([awaitValidated]).
 *
 * The policy half is pure and unit-tested; the platform reads are
 * the thin helpers below.
 */
object UpdateGatePolicy {
    /** An update check is attempted only on a validated network. */
    fun shouldAttempt(validated: Boolean): Boolean = validated
}

/** True when the device's active network is validated (actually reaches the internet). */
fun isValidated(context: Context): Boolean {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }
    @Suppress("DEPRECATION")
    return cm.activeNetworkInfo?.isConnected == true
}

/**
 * Run [onReady] once a validated network is available: immediately
 * when one already is, otherwise when the network callback reports
 * one (the callback unregisters itself on firing, so [onReady]
 * runs at most once). Best-effort: if the callback cannot be
 * registered, [onReady] simply never runs — the next launch's
 * check is the fallback, exactly the old offline behaviour.
 */
fun awaitValidated(context: Context, onReady: () -> Unit) {
    if (UpdateGatePolicy.shouldAttempt(isValidated(context))) {
        onReady()
        return
    }
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                runCatching { cm.unregisterNetworkCallback(this) }
                onReady()
            }
        }
    }
    runCatching {
        cm.registerNetworkCallback(
            NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build(),
            callback,
        )
    }
}
