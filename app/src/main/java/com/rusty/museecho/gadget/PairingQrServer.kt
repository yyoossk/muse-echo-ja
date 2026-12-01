package com.rusty.museecho.gadget

import java.io.BufferedInputStream
import java.io.Closeable
import java.io.File
import java.net.ServerSocket
import java.net.Socket

/**
 * The receiving half of the QR pairing transfer: a one-shot HTTP server
 * on the LAN ([PairingQr.PORT]), alive only while the receive dialog is
 * open. It accepts a single `POST /pairing` carrying the one-time token
 * (as the `code` query parameter or the [PairingQr.TOKEN_HEADER] header)
 * and the base64 JSON payload ([PairingQr.decodePayload]); a wrong token
 * or a malformed body is answered with an error and the server keeps
 * listening. On success the files land in [dropDir] — the external files
 * dir the startup import reads — [onReceived] fires, and the server
 * stops. Plain [ServerSocket], no server library.
 */
class PairingQrServer(
    private val token: String,
    private val dropDir: File,
    private val onReceived: () -> Unit,
    private val onError: (String) -> Unit = {},
) : Closeable {
    @Volatile private var closed = false
    @Volatile private var succeeded = false
    @Volatile private var socket: ServerSocket? = null
    private var thread: Thread? = null

    fun start() {
        thread = Thread({ run() }, "pairing-qr-server").apply {
            isDaemon = true
            start()
        }
    }

    private fun run() {
        val server = try {
            ServerSocket(PairingQr.PORT)
        } catch (e: Exception) {
            onError("受け取りを開始できませんでした： ${e.message ?: "ポートを開けません"}")
            return
        }
        socket = server
        try {
            while (!closed && !succeeded) {
                val client = try {
                    server.accept()
                } catch (e: Exception) {
                    break // closed, or the socket died
                }
                runCatching { handle(client) }
                    .onFailure { GadgetState.log("QR受け取りでエラー： ${it.message}") }
            }
        } finally {
            runCatching { server.close() }
        }
    }

    private fun handle(client: Socket) {
        client.use { s ->
            s.soTimeout = 15_000
            val input = BufferedInputStream(s.getInputStream())
            val output = s.getOutputStream()

            fun reply(code: Int, message: String) {
                val body = if (code == 200) """{"ok":true}""" else """{"ok":false}"""
                val head = "HTTP/1.1 $code $message\r\n" +
                    "Content-Type: application/json\r\n" +
                    "Content-Length: ${body.toByteArray(Charsets.UTF_8).size}\r\n" +
                    "Connection: close\r\n\r\n"
                output.write(head.toByteArray(Charsets.US_ASCII))
                output.write(body.toByteArray(Charsets.UTF_8))
                output.flush()
            }

            val requestLine = readLine(input) ?: return
            val parts = requestLine.split(' ')
            if (parts.size < 2) {
                reply(400, "Bad Request")
                return
            }
            if (parts[0] != "POST") {
                reply(405, "Method Not Allowed")
                return
            }
            val target = parts[1]
            if (target.substringBefore('?') != PairingQr.PATH) {
                reply(404, "Not Found")
                return
            }
            var contentLength = -1
            var headerToken: String? = null
            while (true) {
                val line = readLine(input) ?: return
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon <= 0) continue
                val name = line.substring(0, colon).trim().lowercase()
                val value = line.substring(colon + 1).trim()
                when (name) {
                    "content-length" -> contentLength = value.toIntOrNull() ?: -1
                    PairingQr.TOKEN_HEADER.lowercase() -> headerToken = value
                }
            }
            val queryToken = target.substringAfter('?', "")
                .split('&').firstOrNull { it.startsWith("${PairingQr.TOKEN_PARAM}=") }
                ?.substringAfter('=')
                ?.let { runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrNull() }
            if (!PairingQr.tokenMatches(token, headerToken ?: queryToken)) {
                reply(403, "Forbidden")
                return
            }
            if (contentLength < 0 || contentLength > PairingQr.MAX_BODY_BYTES) {
                reply(400, "Bad Request")
                return
            }
            val body = ByteArray(contentLength)
            var read = 0
            while (read < contentLength) {
                val n = input.read(body, read, contentLength - read)
                if (n < 0) break
                read += n
            }
            if (read < contentLength) {
                reply(400, "Bad Request")
                return
            }
            val files = PairingQr.decodePayload(String(body, Charsets.UTF_8))
            if (files == null) {
                reply(400, "Bad Request")
                return
            }
            val written = PairingQr.writeReceived(dropDir, files)
            GadgetState.log("QRコードでペアリング情報を受け取りました（${written.joinToString("、")}）")
            reply(200, "OK")
            succeeded = true
            onReceived()
        }
    }

    /** One CRLF/LF-terminated line, without the terminator; null on immediate EOF. */
    private fun readLine(input: BufferedInputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
        }
        return sb.toString()
    }

    override fun close() {
        closed = true
        runCatching { socket?.close() }
    }
}
