package com.rusty.museecho.gadget

import com.rusty.museecho.protocol.Store
import java.io.File
import java.nio.file.Files
import java.util.Base64
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingQrTest {
    private val identity = """{"mac":"AA:BB:CC:DD:EE:FF"}""".toByteArray(Charsets.UTF_8)
    private val pairing = """{"access_token":"a","refresh_token":"r"}""".toByteArray(Charsets.UTF_8)
    private val sdkToken = "mgst_example".toByteArray(Charsets.UTF_8)

    private fun fullSet(): Map<String, ByteArray> = linkedMapOf(
        Store.IDENTITY_FILE to identity,
        Store.PAIRING_FILE to pairing,
        Store.SDK_TOKEN_FILE to sdkToken,
    )

    private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    // -- Payload codec ------------------------------------------------------

    @Test
    fun payloadRoundTrips() {
        val decoded = PairingQr.decodePayload(PairingQr.encodePayload(fullSet()))
        assertNotNull(decoded)
        assertEquals(PairingExport.FILE_NAMES, decoded!!.keys.toList())
        assertArrayEquals(identity, decoded[Store.IDENTITY_FILE])
        assertArrayEquals(pairing, decoded[Store.PAIRING_FILE])
        assertArrayEquals(sdkToken, decoded[Store.SDK_TOKEN_FILE])
    }

    @Test
    fun payloadCarriesBinaryContentUnchanged() {
        val binary = ByteArray(256) { it.toByte() }
        val files = fullSet() + (Store.SDK_TOKEN_FILE to binary)
        val decoded = PairingQr.decodePayload(PairingQr.encodePayload(files))
        assertArrayEquals(binary, decoded!![Store.SDK_TOKEN_FILE])
    }

    @Test
    fun decodeRejectsMissingAndExtraFiles() {
        val missing = """{"${Store.IDENTITY_FILE}":"${b64(identity)}","${Store.PAIRING_FILE}":"${b64(pairing)}"}"""
        assertNull(PairingQr.decodePayload(missing))
        val extra = PairingQr.encodePayload(fullSet()).dropLast(1) + ""","extra.txt":"${b64(sdkToken)}"}"""
        assertNull(PairingQr.decodePayload(extra))
    }

    @Test
    fun decodeRejectsMalformedBodies() {
        assertNull(PairingQr.decodePayload("not json"))
        assertNull(PairingQr.decodePayload("""["identity.json"]"""))
        assertNull(PairingQr.decodePayload(""))
        // Bad base64 in one entry.
        val badB64 = """{"${Store.IDENTITY_FILE}":"${b64(identity)}","${Store.PAIRING_FILE}":"${b64(pairing)}","${Store.SDK_TOKEN_FILE}":"!!!"}"""
        assertNull(PairingQr.decodePayload(badB64))
        // Empty file content.
        val empty = """{"${Store.IDENTITY_FILE}":"${b64(identity)}","${Store.PAIRING_FILE}":"${b64(pairing)}","${Store.SDK_TOKEN_FILE}":""}"""
        assertNull(PairingQr.decodePayload(empty))
        // identity.json that is not itself a JSON object.
        val notJson = """{"${Store.IDENTITY_FILE}":"${b64("hello".toByteArray())}","${Store.PAIRING_FILE}":"${b64(pairing)}","${Store.SDK_TOKEN_FILE}":"${b64(sdkToken)}"}"""
        assertNull(PairingQr.decodePayload(notJson))
    }

    @Test
    fun writeReceivedUsesExactNames() {
        val dir = Files.createTempDirectory("pairqr").toFile()
        val written = PairingQr.writeReceived(dir, fullSet())
        assertEquals(PairingExport.FILE_NAMES, written)
        assertArrayEquals(identity, File(dir, Store.IDENTITY_FILE).readBytes())
        assertArrayEquals(pairing, File(dir, Store.PAIRING_FILE).readBytes())
        assertArrayEquals(sdkToken, File(dir, Store.SDK_TOKEN_FILE).readBytes())
    }

    // -- Token --------------------------------------------------------------

    @Test
    fun tokensAreRandomAndMatchExactly() {
        val a = PairingQr.newToken()
        val b = PairingQr.newToken()
        assertTrue(a != b)
        assertTrue(a.length >= 32)
        assertTrue(PairingQr.tokenMatches(a, a))
        assertFalse(PairingQr.tokenMatches(a, b))
        assertFalse(PairingQr.tokenMatches(a, a.dropLast(1)))
        assertFalse(PairingQr.tokenMatches(a, null))
        assertFalse(PairingQr.tokenMatches(a, ""))
    }

    // -- QR target parsing ----------------------------------------------------

    @Test
    fun receiveUrlParsesBackToTarget() {
        val token = PairingQr.newToken()
        val url = PairingQr.receiveUrl("192.168.1.10", token)
        assertEquals("http://192.168.1.10:8933/pairing?code=$token", url)
        val target = PairingQr.parseTarget(url)
        assertNotNull(target)
        assertEquals("192.168.1.10", target!!.host)
        assertEquals(PairingQr.PORT, target.port)
        assertEquals(token, target.token)
    }

    @Test
    fun parseTargetRejectsOtherCodes() {
        val token = PairingQr.newToken()
        assertNull(PairingQr.parseTarget("https://192.168.1.10:8933/pairing?code=$token"))
        assertNull(PairingQr.parseTarget("http://192.168.1.10:8933/other?code=$token"))
        assertNull(PairingQr.parseTarget("http://192.168.1.10:8933/pairing"))
        assertNull(PairingQr.parseTarget("http://192.168.1.10:8933/pairing?code="))
        assertNull(PairingQr.parseTarget("WIFI:T:WPA;S:example;;"))
        assertNull(PairingQr.parseTarget("just some text"))
        assertNull(PairingQr.parseTarget(""))
    }

    // -- Luminance rotation ---------------------------------------------------

    @Test
    fun rotateLuminanceQuarterTurns() {
        // 3 wide, 2 tall: rows [0 1 2] [3 4 5].
        val data = byteArrayOf(0, 1, 2, 3, 4, 5)
        val r0 = PairingQr.rotateLuminance(data, 3, 2, 0)
        assertEquals(3, r0.width)
        assertEquals(2, r0.height)
        assertArrayEquals(data, r0.data)

        // Clockwise: rows become [3 0] [4 1] [5 2].
        val r90 = PairingQr.rotateLuminance(data, 3, 2, 90)
        assertEquals(2, r90.width)
        assertEquals(3, r90.height)
        assertArrayEquals(byteArrayOf(3, 0, 4, 1, 5, 2), r90.data)

        val r180 = PairingQr.rotateLuminance(data, 3, 2, 180)
        assertEquals(3, r180.width)
        assertEquals(2, r180.height)
        assertArrayEquals(byteArrayOf(5, 4, 3, 2, 1, 0), r180.data)

        // Counter-clockwise: rows become [2 5] [1 4] [0 3].
        val r270 = PairingQr.rotateLuminance(data, 3, 2, 270)
        assertEquals(2, r270.width)
        assertEquals(3, r270.height)
        assertArrayEquals(byteArrayOf(2, 5, 1, 4, 0, 3), r270.data)
    }
}
