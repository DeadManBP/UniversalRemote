package com.deadmanbp.universalremote

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyPairGenerator
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec

class XboxSmartGlassTest {
    @Test
    fun discoveryRequestPacketMatchesSpec() {
        val pkt = XboxDiscovery.buildDiscoveryRequest()
        assertEquals(16, pkt.size)
        val buf = ByteBuffer.wrap(pkt).order(ByteOrder.BIG_ENDIAN)
        assertEquals(0xDD00, buf.short.toInt() and 0xFFFF)
        assertEquals(10, buf.short.toInt() and 0xFFFF)
        assertEquals(0, buf.short.toInt() and 0xFFFF) // version 0
        assertEquals(0, buf.int) // flags
        assertEquals(8, buf.short.toInt() and 0xFFFF) // Android client type
        assertEquals(0, buf.short.toInt() and 0xFFFF) // min version
        assertEquals(2, buf.short.toInt() and 0xFFFF) // max version
    }

    @Test
    fun powerOnPacketEncodesLiveIdAsSgString() {
        val liveId = "FD00112233445566"
        val pkt = XboxDiscovery.buildPowerOnPacket(liveId)
        val buf = ByteBuffer.wrap(pkt).order(ByteOrder.BIG_ENDIAN)
        assertEquals(0xDD02, buf.short.toInt() and 0xFFFF)
        val unprotectedLen = buf.short.toInt() and 0xFFFF
        assertEquals(2 + liveId.length + 1, unprotectedLen)
        assertEquals(2, buf.short.toInt() and 0xFFFF) // version 2
        assertEquals(liveId, XboxPacketUtil.readSgString(buf))
    }

    @Test
    fun cryptoRoundTripAndSmartGlassPadding() {
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec("secp256r1"))
        val consoleKey = kpg.generateKeyPair().public as ECPublicKey

        val crypto = XboxCrypto.fromConsolePublicKey(consoleKey)
        assertEquals(0, crypto.publicKeyType)
        assertEquals(64, crypto.publicKeyBytes.size)

        // 16-byte aligned plaintext should NOT be padded in SmartGlass
        val aligned = ByteArray(16) { it.toByte() }
        assertEquals(16, crypto.padSmartGlass(aligned).size)

        // 12-byte plaintext should be padded with 4 bytes of 0x04
        val unaligned = ByteArray(12) { 0x5A }
        val padded = crypto.padSmartGlass(unaligned)
        assertEquals(16, padded.size)
        assertEquals(4, padded[15].toInt())

        // Encrypt + HMAC verify + decrypt round-trip
        val iv = ByteArray(16) { 0x11 }
        val encrypted = crypto.encrypt(iv, unaligned)
        val packet = encrypted + crypto.hmac(encrypted)
        assertTrue(crypto.verify(packet))

        val decrypted = crypto.decrypt(iv, encrypted)
        assertArrayEquals(unaligned, decrypted.copyOfRange(0, unaligned.size))
    }

    @Test
    fun connectRequestFragmentsLargeXstsToken() {
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec("secp256r1"))
        val consoleKey = kpg.generateKeyPair().public as ECPublicKey
        val crypto = XboxCrypto.fromConsolePublicKey(consoleKey)
        val client = XboxRemoteClient(onStatus = {}, onConnected = {})

        val small = client.buildConnectRequests(crypto, java.util.UUID.randomUUID(), "uhs123", "short_jwt")
        assertEquals(1, small.size)

        val largeJwt = "A".repeat(2500)
        val fragmented = client.buildConnectRequests(crypto, java.util.UUID.randomUUID(), "uhs123", largeJwt)
        assertEquals(3, fragmented.size)
        for (pkt in fragmented) {
            assertTrue(crypto.verify(pkt))
            assertTrue(pkt.size <= 1080)
        }
    }

    @Test
    fun derToRaw64ConvertsEcdsaSignature() {
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec("secp256r1"))
        val kp = kpg.generateKeyPair()
        val sig = java.security.Signature.getInstance("SHA256withECDSA")
        sig.initSign(kp.private)
        sig.update("hello xbox".toByteArray())
        val raw64 = XboxRequestSigner.derToRaw64(sig.sign())
        assertEquals(64, raw64.size)
    }
}
