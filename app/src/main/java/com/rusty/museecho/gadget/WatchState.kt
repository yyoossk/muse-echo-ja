package com.rusty.museecho.gadget

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * What the background watchers know about the world (round-5
 * lightweighting): the hub's server and homelab health, whether the
 * TV is playing, whether Muse is busy on the laptop, whether the
 * internet answers, and what the room's light is doing.
 *
 * This state used to sit inside [GadgetState] alongside everything
 * else — one holder for the conversation, the character, the timers
 * and the watchers alike — so any screen's state lived in the same
 * object as every other's. The watcher slice is now its own holder:
 * it is written only by GadgetService's polling loops and the light
 * listener, and read only by the screens that show the world (the
 * home/dashboard status lines, the homelab page, the night logic).
 * An update here can no longer even be in the same object as a
 * conversation update, and the screens that follow the watchers
 * collect from here alone.
 */
object WatchState {
    /** Homelab health from the Latitude's echo-hub (null until first fetched or if unreachable). */
    private val _server = MutableStateFlow<com.rusty.museecho.integrations.ServerStatus?>(null)
    val server: StateFlow<com.rusty.museecho.integrations.ServerStatus?> = _server.asStateFlow()

    fun setServer(s: com.rusty.museecho.integrations.ServerStatus?) {
        _server.value = s
    }

    /** Whether the server status pill is shown (a setup toggle). */
    private val _serverPill = MutableStateFlow(true)
    val serverPill: StateFlow<Boolean> = _serverPill.asStateFlow()

    fun setServerPill(on: Boolean) {
        _serverPill.value = on
    }

    /** The homelab page's data, fetched while it's on screen. */
    private val _homelab = MutableStateFlow<com.rusty.museecho.integrations.Homelab?>(null)
    val homelab: StateFlow<com.rusty.museecho.integrations.Homelab?> = _homelab.asStateFlow()

    /**
     * When the current homelab value was fetched (round-8
     * lightweighting, see [WatcherFreshness]): the page reads the
     * cached value instead of refetching on open while it is
     * younger than the page's own poll cadence.
     */
    @Volatile
    var homelabAtMs: Long = 0L
        private set

    fun setHomelab(h: com.rusty.museecho.integrations.Homelab?) {
        _homelab.value = h
        if (h != null) homelabAtMs = System.currentTimeMillis()
    }

    /** The living-room Roku is playing something (polled while it's on). */
    private val _tvPlaying = MutableStateFlow(false)
    val tvPlaying: StateFlow<Boolean> = _tvPlaying.asStateFlow()

    fun setTvPlaying(on: Boolean) {
        _tvPlaying.value = on
    }

    /** Muse is busy on the Latitude right now (an SSH session or a gadget command), per the echo-hub. */
    private val _museBusy = MutableStateFlow(false)
    val museBusy: StateFlow<Boolean> = _museBusy.asStateFlow()

    fun setMuseBusy(on: Boolean) {
        _museBusy.value = on
    }

    /** The internet answers (null: not checked yet). Wi-Fi can be up while this is false. */
    private val _internet = MutableStateFlow<Boolean?>(null)
    val internet: StateFlow<Boolean?> = _internet.asStateFlow()

    fun setInternet(on: Boolean?) {
        _internet.value = on
    }

    /** The room's lights are off (the Echo's light sensor, with some hysteresis). Null: no sensor. */
    private val _roomDark = MutableStateFlow<Boolean?>(null)
    val roomDark: StateFlow<Boolean?> = _roomDark.asStateFlow()

    fun setRoomDark(dark: Boolean) {
        _roomDark.value = dark
    }

    /** Room light from the sensor, lux (-1 until it reports). */
    @Volatile
    var lux = -1f
}
