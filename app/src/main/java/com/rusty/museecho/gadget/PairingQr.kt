package com.rusty.museecho.gadget

import android.content.Context
import android.net.wifi.WifiManager
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Pairing-info transfer by QR code: the receiving device shows a QR code
 * holding a one-time URL on the local network; the already-paired phone
 * scans it with this app and POSTs the three pairing files
 * (`identity.json`, `pairing.json`, `sdk_token` — see [PairingExport]) to
 * that URL. The receiver writes them into its external files dir, where
 * the startup import (GadgetService.importDroppedFiles) picks them up —
 * the same landing spot an `adb push` uses, without the cable.
 *
 * Everything except [lanIpAddress] is pure and unit-tested: the payload
 * codec, the token check, the QR target parsing and the camera luminance
 * rotation. The HTTP server is [PairingQrServer], the sending half is
 * [PairingQrSender], and the dialogs live in ui/PairingQrUi.kt.
 */
object PairingQr {
    /** LAN port of the one-shot receiver (8932 is the hub's upload port). */
    const val PORT = 8933
    const val PATH = "/pairing"
    const val TOKEN_PARAM = "code"
    const val TOKEN_HEADER = "X-Pairing-Code"

    /** The largest POST body accepted; the three files are a few KB. */
    const val MAX_BODY_BYTES = 1_048_576

    private val json = Json { ignoreUnknownKeys = false }

    /** A parsed QR target: where to POST, and the one-time token. */
    data class Target(val host: String, val port: Int, val token: String)

    /** A fresh one-time token (24 random bytes, hex). */
    fun newToken(): String {
        val bytes = ByteArray(24)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    /** The URL the receiving device encodes into its QR code. */
    fun receiveUrl(ip: String, token: String): String =
        "http://$ip:$PORT$PATH?$TOKEN_PARAM=$token"

    /**
     * Parse a scanned QR text into a [Target]; null when it is not one of
     * this feature's URLs (wrong scheme/host/path, or no token).
     */
    fun parseTarget(text: String): Target? {
        val uri = runCatching { URI(text.trim()) }.getOrNull() ?: return null
        if (uri.scheme != "http") return null
        val host = uri.host?.takeIf { it.isNotBlank() } ?: return null
        if (uri.path != PATH) return null
        val token = queryParam(uri.rawQuery, TOKEN_PARAM)?.takeIf { it.isNotBlank() } ?: return null
        val port = if (uri.port in 1..65535) uri.port else PORT
        return Target(host, port, token)
    }

    private fun queryParam(query: String?, name: String): String? {
        if (query == null) return null
        for (part in query.split('&')) {
            val eq = part.indexOf('=')
            if (eq <= 0) continue
            if (part.substring(0, eq) == name) {
                return runCatching {
                    java.net.URLDecoder.decode(part.substring(eq + 1), "UTF-8")
                }.getOrNull()
            }
        }
        return null
    }

    /** One-time token check (constant-time, so the LAN can't probe it byte by byte). */
    fun tokenMatches(expected: String, given: String?): Boolean {
        if (given == null) return false
        return MessageDigest.isEqual(
            expected.toByteArray(Charsets.UTF_8),
            given.toByteArray(Charsets.UTF_8),
        )
    }

    /**
     * The POST body: a JSON object mapping each pairing filename to the
     * file's base64. Files are emitted in [PairingExport.FILE_NAMES] order;
     * names outside that set are dropped.
     */
    fun encodePayload(files: Map<String, ByteArray>): String {
        val obj = buildJsonObject {
            for (name in PairingExport.FILE_NAMES) {
                val bytes = files[name] ?: continue
                put(name, JsonPrimitive(Base64.getEncoder().encodeToString(bytes)))
            }
        }
        return obj.toString()
    }

    /**
     * Parse and validate a POST body; null when it is malformed: not a
     * JSON object, not exactly the three pairing filenames, a value that
     * is not valid base64, an empty file, or a JSON file whose content is
     * not itself a JSON object.
     */
    fun decodePayload(body: String): Map<String, ByteArray>? {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        if (root.keys != PairingExport.FILE_NAMES.toSet()) return null
        val out = LinkedHashMap<String, ByteArray>()
        for (name in PairingExport.FILE_NAMES) {
            val text = runCatching { root.getValue(name).jsonPrimitive.contentOrNull }
                .getOrNull() ?: return null
            val bytes = runCatching { Base64.getDecoder().decode(text) }.getOrNull() ?: return null
            if (bytes.isEmpty()) return null
            out[name] = bytes
        }
        // The two JSON files must really be JSON objects, so a garbage
        // body is rejected (and the receiver keeps listening) instead of
        // being imported and leaving the device silently unpaired.
        for (name in listOf(PairingExport.FILE_NAMES[0], PairingExport.FILE_NAMES[1])) {
            val text = out.getValue(name).toString(Charsets.UTF_8)
            runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
        }
        if (out.getValue(PairingExport.FILE_NAMES[2]).toString(Charsets.UTF_8).isBlank()) return null
        return out
    }

    /** Write received files into [dir] under their exact names; returns the names written. */
    fun writeReceived(dir: File, files: Map<String, ByteArray>): List<String> {
        dir.mkdirs()
        val written = mutableListOf<String>()
        for (name in PairingExport.FILE_NAMES) {
            val bytes = files[name] ?: continue
            File(dir, name).writeBytes(bytes)
            written += name
        }
        return written
    }

    /**
     * This device's LAN (Wi-Fi) IPv4 address for the QR URL, or null when
     * the device has no LAN address (the dialog then explains instead of
     * showing a code). WifiManager first; the interface scan is the
     * fallback for builds whose WifiInfo comes back redacted.
     */
    fun lanIpAddress(context: Context): String? {
        runCatching {
            val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
            @Suppress("DEPRECATION")
            val ip = wifi?.connectionInfo?.ipAddress ?: 0
            if (ip != 0) {
                return "%d.%d.%d.%d".format(
                    ip and 0xff, ip shr 8 and 0xff, ip shr 16 and 0xff, ip shr 24 and 0xff,
                )
            }
        }
        runCatching {
            var fallback: String? = null
            val ifaces = NetworkInterface.getNetworkInterfaces()
            while (ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val host = addr.hostAddress ?: continue
                        if (iface.name.startsWith("wlan") || iface.name.startsWith("ap")) return host
                        if (fallback == null) fallback = host
                    }
                }
            }
            return fallback
        }
        return null
    }

    /** A camera luminance plane after rotation, with its new dimensions. */
    class Rotated(val data: ByteArray, val width: Int, val height: Int)

    /**
     * Rotate a row-major luminance buffer clockwise by [degrees]
     * (0/90/180/270; anything else is returned unrotated). ZXing reads QR
     * codes at any angle, but an upright buffer decodes faster and more
     * reliably on the slow Echo-class CPUs this app also runs on.
     */
    fun rotateLuminance(data: ByteArray, width: Int, height: Int, degrees: Int): Rotated {
        if (width <= 0 || height <= 0 || data.size < width * height) return Rotated(data, width, height)
        return when (((degrees % 360) + 360) % 360) {
            90 -> {
                val out = ByteArray(width * height)
                for (y in 0 until height) for (x in 0 until width) {
                    out[x * height + (height - 1 - y)] = data[y * width + x]
                }
                Rotated(out, height, width)
            }
            180 -> {
                val out = ByteArray(width * height)
                for (i in out.indices) out[i] = data[width * height - 1 - i]
                Rotated(out, width, height)
            }
            270 -> {
                val out = ByteArray(width * height)
                for (y in 0 until height) for (x in 0 until width) {
                    out[(width - 1 - x) * height + y] = data[y * width + x]
                }
                Rotated(out, height, width)
            }
            else -> Rotated(data, width, height)
        }
    }
}
