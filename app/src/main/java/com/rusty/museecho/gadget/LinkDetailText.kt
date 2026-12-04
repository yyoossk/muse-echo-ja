package com.rusty.museecho.gadget

/**
 * The user-visible detail text for the Muse link states, as pure
 * functions so the wording can be unit-tested.
 *
 * These strings are what [GadgetState.setLink]'s detail carries: the
 * muse screen's status chip and the setup panel show them verbatim,
 * and the foreground notification shows the RECONNECTING one as its
 * text. They were upstream's English ("Looking up your Muse",
 * "Reconnecting in 30s", …) long after everything around them had
 * been translated — the user reported an English "notification" on
 * the muse screen, and this was it. The wording matches the Japanese
 * already used in GadgetService.notificationText ("…に接続", "接続中…",
 * "再接続中…") and in the runner's own log line for the reconnect
 * wait ("N 秒後に再接続します").
 */
object LinkDetailText {
    /** CONNECTING while the leased VMs are being fetched. */
    const val LOOKING_UP = "Muse を探しています"

    /** RECONNECTING: the VM list could not be fetched, or held no Muse. */
    fun unreachable(status: Int?): String =
        if (status == null) "Muse に接続できません" else "Muse が見つかりません（HTTP $status）"

    /** RECONNECTING: the backoff wait before the next attempt. */
    fun reconnecting(delayMs: Long): String = "${delayMs / 1000} 秒後に再接続します"

    /** CONNECTING: the session to [name] (a VM's friendly name) is being opened. */
    fun connectingTo(name: String): String = "$name に接続中…"
}
