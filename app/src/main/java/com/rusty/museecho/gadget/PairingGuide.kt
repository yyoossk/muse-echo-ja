package com.rusty.museecho.gadget

/**
 * The step-by-step checks shown when pairing fails, in the order a
 * person should actually work through them: the phone's Bluetooth,
 * the same-device trap (pairing must come from *another* device's
 * Muse app — a phone never discovers its own BLE advertisements),
 * the SDK token on this device, the app-side developer mode, the
 * network both sides share, and finally just trying again up close.
 */
object PairingGuide {
    val steps: List<String> = listOf(
        "スマホの Bluetooth がオンで、Muse アプリに Bluetooth の許可があるか確認してください。",
        "ペアリングは、別の端末の Muse アプリから行ってください（同じ端末同士ではできません）。",
        "この画面の「1 · SDKトークン」に、トークンが保存されているか確認してください。",
        "Muse アプリの設定で開発者モードをオンにして、「デバイスを追加」にこの端末の名前が出るか確認してください。",
        "この端末とスマホが、どちらも Wi-Fi につながっているか確認してください。",
        "スマホをこの端末に近づけて、「ペアリング開始」を押し直してください。",
    )

    /** Show the guide when pairing has failed, or when the user asked for it. */
    fun shouldShow(failed: Boolean, asked: Boolean): Boolean = failed || asked
}
