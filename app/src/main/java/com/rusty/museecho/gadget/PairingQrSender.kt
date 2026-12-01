package com.rusty.museecho.gadget

import android.content.Context
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * The sending half of the QR pairing transfer: POST this device's three
 * pairing files (the same set [PairingExport] writes out) to the URL a
 * receiving device encoded in its QR code. The token travels in the
 * `code` query parameter, exactly as it appeared in the code.
 */
object PairingQrSender {
    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    /** Null on success, else what went wrong in Japanese. */
    suspend fun send(context: Context, target: PairingQr.Target): String? =
        withContext(Dispatchers.IO) {
            val appCtx = context.applicationContext
            val byName = PairingExport.stateFiles(appCtx.filesDir)
                .associate { it.name to it.readBytes() }
            if (!byName.keys.containsAll(PairingExport.FILE_NAMES)) {
                return@withContext "送るペアリング情報がそろっていません。先にこの端末でペアリングしてください。"
            }
            val url = "http://${target.host}:${target.port}${PairingQr.PATH}" +
                "?${PairingQr.TOKEN_PARAM}=${target.token}"
            val request = Request.Builder()
                .url(url)
                .post(PairingQr.encodePayload(byName)
                    .toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            try {
                http.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        GadgetState.log("ペアリング情報をQRコードで送りました")
                        null
                    } else {
                        "送信先がエラーを返しました（${response.code}）"
                    }
                }
            } catch (e: Exception) {
                "送信できませんでした： ${e.message ?: "通信エラー"}"
            }
        }
}
