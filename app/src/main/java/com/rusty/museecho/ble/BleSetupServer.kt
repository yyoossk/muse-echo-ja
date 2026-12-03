package com.rusty.museecho.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import com.rusty.museecho.protocol.BleFraming
import com.rusty.museecho.protocol.SetupController
import java.util.UUID
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/**
 * The Muse Gadget setup service as an Android GATT peripheral: the same
 * service and characteristics the Linux SDK registers with BlueZ. The phone
 * writes commands to RX and gets responses as TX notifications.
 *
 * On API 30 none of this needs a runtime permission (BLUETOOTH and
 * BLUETOOTH_ADMIN are install-time), but the radio has to support LE
 * peripheral mode, which [start] reports.
 */
@SuppressLint("MissingPermission")
class BleSetupServer(
    private val context: Context,
    private val localName: String,
    private val onWrite: (ByteArray) -> Unit,
    private val onConnected: () -> Unit,
    private val onDisconnect: () -> Unit,
    private val log: (String) -> Unit,
) : SetupController.Transport {
    sealed class StartResult {
        data object Ok : StartResult()
        data class Unsupported(val why: String) : StartResult()
    }

    private val manager = context.getSystemService(BluetoothManager::class.java)
    private val adapter: BluetoothAdapter? = manager?.adapter
    private val main = Handler(Looper.getMainLooper())
    private var server: BluetoothGattServer? = null
    private var tx: BluetoothGattCharacteristic? = null
    private var savedName: String? = null
    private val sent = Semaphore(0)

    @Volatile
    private var device: BluetoothDevice? = null

    @Volatile
    private var mtu = BleFraming.DEFAULT_ATT_MTU

    @Volatile
    private var notifying = false

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
            log("advertising as $localName")
        }

        override fun onStartFailure(errorCode: Int) {
            log("advertising failed: ${advertiseError(errorCode)}")
            failure?.invoke(advertiseError(errorCode))
        }
    }

    /** Called if advertising fails after [start] returned. */
    var failure: ((String) -> Unit)? = null

    // -- Advertising pause while connected (round-10 lightweighting) --------
    //
    // The setup advertisement exists so a phone can FIND this
    // server. Once a phone is connected, the advertisement is pure
    // radio noise (and battery) — the peer already has the link —
    // so advertising stops for the connection's lifetime and
    // resumes on disconnect, when discovery matters again. The
    // parameters are kept from start() so the resume is the exact
    // advertisement the phone originally found.

    /** The advertiser and parameters from [start], kept for the disconnect resume. */
    private var advertiser: android.bluetooth.le.BluetoothLeAdvertiser? = null
    private var advSettings: AdvertiseSettings? = null
    private var advData: AdvertiseData? = null
    private var advScanResponse: AdvertiseData? = null

    /** True between a successful [start] and [stop]: disconnects resume advertising only while running. */
    @Volatile
    private var running = false

    private fun startAdvertising() {
        val a = advertiser ?: return
        val s = advSettings ?: return
        val d = advData ?: return
        runCatching { a.startAdvertising(s, d, advScanResponse, advertiseCallback) }
    }

    private fun stopAdvertising() {
        val a = advertiser ?: return
        runCatching { a.stopAdvertising(advertiseCallback) }
    }

    fun start(): StartResult {
        val a = adapter ?: return StartResult.Unsupported("この端末には Bluetooth アダプターがありません")
        if (!a.isEnabled) return StartResult.Unsupported("Bluetooth がオフです。設定でオンにしてください")
        // Only *multiple* simultaneous advertisements are reported here; one
        // legacy advertisement can still work, so let the attempt decide
        // (a real failure arrives in onStartFailure).
        if (!a.isMultipleAdvertisementSupported) log("chip reports no multi-advertisement support; trying one anyway")
        var advertiser = a.bluetoothLeAdvertiser
            ?: return StartResult.Unsupported("この Bluetooth チップは LE ペリフェラルとして発信できません")

        // Opening the GATT server is a cascade (BUILD_REPORT §33): the
        // stack refuses it transiently often enough that Google's production
        // Car code retries the public call 20 times, and some stacks only
        // answer the hidden LE-transport registration. Phase 1 retries the
        // public call, phase 2 cycles the radio once and retries, phase 3
        // tries the LE-transport variant by reflection. Every attempt is
        // logged with its phase and number, so a photo of the on-screen log
        // shows exactly which phase and attempt opened — or that all failed.
        var opened = openPublicWithRetries(PHASE1_ATTEMPTS, "第1段階")
        var cycled = false
        if (opened == null && cycleBluetooth(a)) {
            // The adapter is known to be on here — start() returned early
            // otherwise — and the cycle brought it back on.
            cycled = true
            opened = openPublicWithRetries(PHASE2_ATTEMPTS, "第2段階")
            if (opened == null) opened = openLeTransportWithRetries()
        }
        if (opened != null && cycled) {
            // The radio was cycled, so the advertiser fetched before the
            // cycle is stale; get a fresh one.
            advertiser = a.bluetoothLeAdvertiser ?: run {
                runCatching { opened?.close() }
                return StartResult.Unsupported("この Bluetooth チップは LE ペリフェラルとして発信できません")
            }
        }
        val gatt = opened ?: return StartResult.Unsupported(
            "GATT サーバーを開けませんでした。Bluetooth をいったんオフにしてからオンに戻すと直ることがあります。" +
                "それでも開けない場合は、ノートPCからペアリングする方法（プロジェクトの tools/pair-via-linux.sh）もあります")
        server = gatt
        val service = BluetoothGattService(SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        service.addCharacteristic(BluetoothGattCharacteristic(
            RX_UUID,
            BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
            BluetoothGattCharacteristic.PERMISSION_WRITE,
        ))
        val txChar = BluetoothGattCharacteristic(
            TX_UUID,
            BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_READ,
        )
        txChar.addDescriptor(BluetoothGattDescriptor(
            CCCD_UUID, BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE,
        ))
        service.addCharacteristic(txChar)
        tx = txChar
        if (!gatt.addService(service)) {
            stop()
            return StartResult.Unsupported("セットアップサービスを登録できませんでした")
        }

        // The phone reads the GAP name as well as the advertised one.
        savedName = a.name
        a.name = localName

        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .setConnectable(true)
            .setTimeout(0)
            .build()
        // Flags (3) + 128-bit service UUID (18) + manufacturer data (5) = 26 of 31 bytes;
        // the name goes in the scan response.
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .setIncludeTxPowerLevel(false)
            .addServiceUuid(ParcelUuid(SERVICE_UUID))
            .addManufacturerData(PAIRED_FLAG_COMPANY_ID, byteArrayOf(0))
            .build()
        val scanResponse = AdvertiseData.Builder().setIncludeDeviceName(true).build()
        this.advertiser = advertiser
        advSettings = settings
        advData = data
        advScanResponse = scanResponse
        running = true
        startAdvertising()
        return StartResult.Ok
    }

    /**
     * Phases 1 and 2 of the opening cascade: try the public
     * [BluetoothManager.openGattServer] up to [attempts] times, logging
     * every attempt with its [phase] label and number (the user reads the
     * log off the screen, so which phase and attempt worked — or that all
     * of them failed — has to be unambiguous). Google's production Car
     * CompanionDeviceSupport retries the same call 20 times
     * (GATT_SERVER_RETRY_LIMIT) because the BLE stack may still be turning
     * on, or a server registration may fail transiently.
     */
    private fun openPublicWithRetries(attempts: Int, phase: String): BluetoothGattServer? {
        for (attempt in 1..attempts) {
            val gatt = runCatching { manager.openGattServer(context, callback) }
                .onFailure { log("GATT サーバーを開く試行で例外（$phase $attempt/$attempts 回目）: ${it.message}") }
                .getOrNull()
            if (gatt != null) {
                log("GATT サーバーを開きました（$phase $attempt/$attempts 回目）")
                return gatt
            }
            log("GATT サーバーを開けませんでした（$phase $attempt/$attempts 回目）")
            if (attempt < attempts) Thread.sleep(CASCADE_RETRY_MS)
        }
        return null
    }

    /**
     * Phase 3 of the opening cascade: the framework's hidden three-arg
     * openGattServer (marked @hide) registers with an explicit transport;
     * AOSP's own tests call it with TRANSPORT_LE, while the public call
     * registers with TRANSPORT_AUTO. Some stacks refuse the AUTO
     * registration but answer the LE one. Reached by reflection only, so
     * any failure — no such method, a hidden-API refusal, a thrown
     * exception — is logged and simply ends the cascade. As a last
     * variant, if the LE attempts return null, the same reflected call is
     * tried once with the application context instead of the service one.
     */
    private fun openLeTransportWithRetries(): BluetoothGattServer? {
        val method = try {
            BluetoothManager::class.java.getMethod(
                "openGattServer",
                Context::class.java,
                BluetoothGattServerCallback::class.java,
                Int::class.javaPrimitiveType,
            )
        } catch (e: Exception) {
            log("LE トランスポートで開く方法がこの端末では見つかりませんでした（${e.javaClass.simpleName}: ${e.message}）")
            return null
        }
        for (attempt in 1..PHASE3_ATTEMPTS) {
            val gatt = invokeLeOpen(method, context, "LE トランスポート", "第3段階 $attempt/$PHASE3_ATTEMPTS 回目")
            if (gatt != null) return gatt
            if (attempt < PHASE3_ATTEMPTS) Thread.sleep(CASCADE_RETRY_MS)
        }
        return invokeLeOpen(method, context.applicationContext, "アプリ全体のコンテキスト＋LE トランスポート", "第3段階 最終")
    }

    /** One reflected LE-transport open attempt; the outcome is logged under [variant] / [label]. */
    private fun invokeLeOpen(
        method: java.lang.reflect.Method,
        ctx: Context,
        variant: String,
        label: String,
    ): BluetoothGattServer? {
        val gatt = runCatching {
            method.invoke(manager, ctx, callback, BluetoothDevice.TRANSPORT_LE) as? BluetoothGattServer
        }.onFailure {
            val cause = (it as? java.lang.reflect.InvocationTargetException)?.targetException ?: it
            log("$variant で GATT サーバーを開く試行で例外（$label）: ${cause.message}")
        }.getOrNull()
        if (gatt != null) log("$variant で GATT サーバーを開きました（$label）")
        else log("$variant で GATT サーバーを開けませんでした（$label）")
        return gatt
    }

    /**
     * Phase 2's radio cycle: off, wait for STATE_OFF, on, wait for
     * STATE_ON. On Android 11 an app holding BLUETOOTH_ADMIN can still do
     * this. Only ever called from [start] — inside a pairing attempt the
     * user started, never at app start — and only when the adapter was on
     * to begin with. Returns true only when the adapter is back on; any
     * failure is logged, and [start] then reports Unsupported with the
     * manual hint.
     */
    @Suppress("DEPRECATION")
    private fun cycleBluetooth(a: BluetoothAdapter): Boolean = runCatching {
        log("Bluetooth をいったんオフにして入れ直します")
        if (!a.disable()) {
            log("Bluetooth をオフにできませんでした")
            return@runCatching false
        }
        if (!awaitAdapterState(a, BluetoothAdapter.STATE_OFF)) {
            log("Bluetooth がオフになりませんでした（今の状態: ${a.state}）。オンに戻します")
            runCatching { a.enable() }
            return@runCatching false
        }
        log("Bluetooth がオフになりました。オンに戻します")
        if (!a.enable()) {
            log("Bluetooth をオンにできませんでした")
            return@runCatching false
        }
        if (!awaitAdapterState(a, BluetoothAdapter.STATE_ON)) {
            log("Bluetooth がオンになりませんでした（今の状態: ${a.state}）")
            return@runCatching false
        }
        log("Bluetooth がオンになりました。GATT サーバーをもう一度開きます")
        true
    }.onFailure { log("Bluetooth の入れ直しで例外: ${it.message}") }.getOrDefault(false)

    /** Poll the adapter until it reaches [wanted] or the timeout runs out. */
    private fun awaitAdapterState(a: BluetoothAdapter, wanted: Int): Boolean {
        val deadline = System.currentTimeMillis() + ADAPTER_STATE_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            if (a.state == wanted) return true
            Thread.sleep(ADAPTER_STATE_POLL_MS)
        }
        return a.state == wanted
    }

    fun stop() {
        running = false
        stopAdvertising()
        advertiser = null
        advSettings = null
        advData = null
        advScanResponse = null
        device?.let { d -> runCatching { server?.cancelConnection(d) } }
        runCatching { server?.close() }
        server = null
        device = null
        savedName?.let { name -> runCatching { adapter?.name = name } }
        savedName = null
    }

    // -- SetupController.Transport ------------------------------------------------

    override fun mtu(): Int = mtu

    override fun sendPackets(packets: List<ByteArray>) {
        packets.forEachIndexed { i, packet ->
            if (i > 0) Thread.sleep(BleFraming.CHUNK_STAGGER_MS)
            val d = device ?: return
            val c = tx ?: return
            val s = server ?: return
            sent.drainPermits()
            @Suppress("DEPRECATION")
            c.value = packet
            if (!notifying) return@forEachIndexed
            @Suppress("DEPRECATION")
            if (s.notifyCharacteristicChanged(d, c, false)) {
                // One notification in flight at a time, or the stack drops them.
                sent.tryAcquire(2, TimeUnit.SECONDS)
            } else {
                log("notification not sent")
            }
        }
    }

    override fun disconnect(delayMs: Long) {
        main.postDelayed({ device?.let { d -> runCatching { server?.cancelConnection(d) } } }, delayMs)
    }

    // -- GATT callbacks -------------------------------------------------------------

    private val callback = object : BluetoothGattServerCallback() {
        override fun onConnectionStateChange(d: BluetoothDevice, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                log("phone connected")
                device = d
                // Nobody needs to discover us while the one peer
                // is connected (round 10): stop advertising until
                // the disconnect below resumes it.
                stopAdvertising()
                onConnected()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED && (device == null || device == d)) {
                log("phone disconnected")
                device = null
                notifying = false
                mtu = BleFraming.DEFAULT_ATT_MTU
                // Discovery matters again (round 10): resume the
                // advertisement, unless stop() already ran (the
                // pairing flow finished and tore the server down).
                if (running) startAdvertising()
                onDisconnect()
            }
        }

        override fun onMtuChanged(d: BluetoothDevice, newMtu: Int) {
            log("ATT MTU $newMtu")
            mtu = newMtu
        }

        override fun onCharacteristicWriteRequest(
            d: BluetoothDevice, requestId: Int, characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray?,
        ) {
            if (responseNeeded) server?.sendResponse(d, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
            if (characteristic.uuid == RX_UUID && value != null) {
                device = d
                onWrite(value)
            }
        }

        override fun onCharacteristicReadRequest(
            d: BluetoothDevice, requestId: Int, offset: Int, characteristic: BluetoothGattCharacteristic,
        ) {
            @Suppress("DEPRECATION")
            val value = characteristic.value ?: ByteArray(0)
            val slice = if (offset < value.size) value.copyOfRange(offset, value.size) else ByteArray(0)
            server?.sendResponse(d, requestId, BluetoothGatt.GATT_SUCCESS, offset, slice)
        }

        override fun onDescriptorWriteRequest(
            d: BluetoothDevice, requestId: Int, descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray?,
        ) {
            if (descriptor.uuid == CCCD_UUID) {
                notifying = value != null && value.isNotEmpty() && (value[0].toInt() and 0x03) != 0
                log(if (notifying) "phone subscribed to responses" else "phone unsubscribed")
            }
            if (responseNeeded) server?.sendResponse(d, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
        }

        override fun onDescriptorReadRequest(d: BluetoothDevice, requestId: Int, offset: Int, descriptor: BluetoothGattDescriptor) {
            val value = if (notifying) BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            else BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
            server?.sendResponse(d, requestId, BluetoothGatt.GATT_SUCCESS, 0, value)
        }

        override fun onNotificationSent(d: BluetoothDevice, status: Int) {
            sent.release()
        }
    }

    companion object {
        val SERVICE_UUID: UUID = UUID.fromString("7fdd3d1c-38ea-46cf-8b46-314ecf5f240c")
        val RX_UUID: UUID = UUID.fromString("4d593029-28a2-4a6e-a1f0-3c2d5e8f9b01")
        val TX_UUID: UUID = UUID.fromString("d75dc4ca-7b2b-4e9c-8f0a-1d2e3f4a5b6c")
        val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        const val PAIRED_FLAG_COMPANY_ID = 0xFFFF
        const val PHASE1_ATTEMPTS = 20
        const val PHASE2_ATTEMPTS = 5
        const val PHASE3_ATTEMPTS = 3
        const val CASCADE_RETRY_MS = 750L
        const val ADAPTER_STATE_TIMEOUT_MS = 10_000L
        const val ADAPTER_STATE_POLL_MS = 250L

        fun advertiseError(code: Int) = when (code) {
            AdvertiseCallback.ADVERTISE_FAILED_DATA_TOO_LARGE -> "アドバタイズデータが大きすぎます"
            AdvertiseCallback.ADVERTISE_FAILED_TOO_MANY_ADVERTISERS -> "アドバタイザーが多すぎます"
            AdvertiseCallback.ADVERTISE_FAILED_ALREADY_STARTED -> "既に発信中です"
            AdvertiseCallback.ADVERTISE_FAILED_INTERNAL_ERROR -> "Bluetooth スタックのエラー"
            AdvertiseCallback.ADVERTISE_FAILED_FEATURE_UNSUPPORTED -> "このチップは LE アドバタイズに対応していません"
            else -> "エラー $code"
        }
    }
}
