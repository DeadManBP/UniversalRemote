package com.deadmanbp.universalremote

import android.util.Log
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

data class XboxDiscoveredConsole(
    val host: String,
    val name: String,
    val uuid: String,
    val liveId: String,
    val flags: Int,
    val certificate: X509Certificate
)

data class XboxMediaState(
    val titleId: Long = 0L,
    val aumId: String = "",
    val title: String = "",
    val subtitle: String = "",
    val playbackStatus: Int = 0
)

object XboxGamepadButtons {
    const val CLEAR = 0x0000
    const val NEXUS = 0x0002
    const val MENU = 0x0004
    const val VIEW = 0x0008
    const val A = 0x0010
    const val B = 0x0020
    const val X = 0x0040
    const val Y = 0x0080
    const val DPAD_UP = 0x0100
    const val DPAD_DOWN = 0x0200
    const val DPAD_LEFT = 0x0400
    const val DPAD_RIGHT = 0x0800
    const val LEFT_SHOULDER = 0x1000
    const val RIGHT_SHOULDER = 0x2000
}

object XboxMediaCommands {
    const val PLAY = 0x0002
    const val PAUSE = 0x0004
    const val PLAY_PAUSE = 0x0008
    const val STOP = 0x0010
    const val NEXT_TRACK = 0x0040
    const val PREVIOUS_TRACK = 0x0080
    const val FAST_FORWARD = 0x0100
    const val REWIND = 0x0200
    const val BACK = 0x1000
}

internal object XboxPacketUtil {
    fun writeSgString(buf: ByteBuffer, value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        buf.putShort(bytes.size.toShort())
        buf.put(bytes)
        buf.put(0.toByte())
    }

    fun readSgString(buf: ByteBuffer): String {
        if (buf.remaining() < 2) return ""
        val len = buf.short.toInt() and 0xFFFF
        if (len == 0) {
            if (buf.remaining() >= 1) buf.get()
            return ""
        }
        val safeLen = minOf(len, buf.remaining())
        val bytes = ByteArray(safeLen)
        buf.get(bytes)
        if (buf.remaining() >= 1) buf.get() // null terminator
        return String(bytes, Charsets.UTF_8)
    }

    fun uuidToBytes(uuid: UUID): ByteArray {
        val buf = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN)
        buf.putLong(uuid.mostSignificantBits)
        buf.putLong(uuid.leastSignificantBits)
        return buf.array()
    }

    fun hexToBytes(hex: String): ByteArray {
        val clean = hex.replace(" ", "")
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    fun bigIntToFixedBytes(value: java.math.BigInteger, size: Int): ByteArray {
        val raw = value.toByteArray()
        val out = ByteArray(size)
        if (raw.size == size) return raw
        if (raw.size > size) {
            // Strip leading sign byte(s)
            System.arraycopy(raw, raw.size - size, out, 0, size)
        } else {
            System.arraycopy(raw, 0, out, size - raw.size, raw.size)
        }
        return out
    }
}

internal class XboxCrypto private constructor(
    val publicKeyType: Int,
    val publicKeyBytes: ByteArray,
    private val encryptKey: ByteArray,
    private val ivKey: ByteArray,
    private val hashKey: ByteArray
) {
    companion object {
        private val KDF_PREPEND = XboxPacketUtil.hexToBytes("D637F1AAE2F0418C")
        private val KDF_APPEND = XboxPacketUtil.hexToBytes("A8F81A574E228AB7")
        private val ZERO_IV = ByteArray(16)

        fun fromConsolePublicKey(foreignKey: ECPublicKey): XboxCrypto {
            val fieldBits = foreignKey.params.curve.field.fieldSize
            val (curveName, keyType, coordSize) = when {
                fieldBits <= 256 -> Triple("secp256r1", 0, 32)
                fieldBits <= 384 -> Triple("secp384r1", 1, 48)
                else -> Triple("secp521r1", 2, 66)
            }

            val kpg = KeyPairGenerator.getInstance("EC")
            kpg.initialize(ECGenParameterSpec(curveName), SecureRandom())
            val keyPair = kpg.generateKeyPair()

            val ka = KeyAgreement.getInstance("ECDH")
            ka.init(keyPair.private)
            ka.doPhase(foreignKey, true)
            val sharedSecret = ka.generateSecret()

            val salted = ByteArray(KDF_PREPEND.size + sharedSecret.size + KDF_APPEND.size)
            System.arraycopy(KDF_PREPEND, 0, salted, 0, KDF_PREPEND.size)
            System.arraycopy(sharedSecret, 0, salted, KDF_PREPEND.size, sharedSecret.size)
            System.arraycopy(KDF_APPEND, 0, salted, KDF_PREPEND.size + sharedSecret.size, KDF_APPEND.size)

            val expanded = MessageDigest.getInstance("SHA-512").digest(salted)
            val encryptKey = expanded.copyOfRange(0, 16)
            val ivKey = expanded.copyOfRange(16, 32)
            val hashKey = expanded.copyOfRange(32, 64)

            val localPub = keyPair.public as ECPublicKey
            val xBytes = XboxPacketUtil.bigIntToFixedBytes(localPub.w.affineX, coordSize)
            val yBytes = XboxPacketUtil.bigIntToFixedBytes(localPub.w.affineY, coordSize)
            val pubBytes = ByteArray(coordSize * 2)
            System.arraycopy(xBytes, 0, pubBytes, 0, coordSize)
            System.arraycopy(yBytes, 0, pubBytes, coordSize, coordSize)

            return XboxCrypto(keyType, pubBytes, encryptKey, ivKey, hashKey)
        }
    }

    fun generateMessageIv(headerFirst16: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/CBC/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(ivKey, "AES"), IvParameterSpec(ZERO_IV))
        return cipher.doFinal(headerFirst16, 0, 16)
    }

    fun padSmartGlass(plaintext: ByteArray): ByteArray {
        val rem = plaintext.size % 16
        if (rem == 0) return plaintext
        val padLen = 16 - rem
        val out = ByteArray(plaintext.size + padLen)
        System.arraycopy(plaintext, 0, out, 0, plaintext.size)
        for (i in plaintext.size until out.size) {
            out[i] = padLen.toByte()
        }
        return out
    }

    fun encrypt(iv: ByteArray, plaintext: ByteArray): ByteArray {
        val padded = padSmartGlass(plaintext)
        val cipher = Cipher.getInstance("AES/CBC/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(encryptKey, "AES"), IvParameterSpec(iv))
        return cipher.doFinal(padded)
    }

    fun decrypt(iv: ByteArray, ciphertext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/CBC/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(encryptKey, "AES"), IvParameterSpec(iv))
        return cipher.doFinal(ciphertext)
    }

    fun hmac(data: ByteArray, offset: Int = 0, length: Int = data.size): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(hashKey, "HmacSHA256"))
        mac.update(data, offset, length)
        return mac.doFinal()
    }

    fun verify(packet: ByteArray): Boolean {
        if (packet.size < 32) return false
        val bodyLen = packet.size - 32
        val expected = hmac(packet, 0, bodyLen)
        val actual = packet.copyOfRange(bodyLen, packet.size)
        return MessageDigest.isEqual(expected, actual)
    }
}

object XboxDiscovery {
    private const val PORT = 5050

    fun buildDiscoveryRequest(): ByteArray {
        val buf = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN)
        buf.putShort(0xDD00.toShort()) // Discovery Request
        buf.putShort(10.toShort())      // Unprotected payload length
        buf.putShort(0.toShort())       // Version = 0
        buf.putInt(0)                   // Flags
        buf.putShort(8.toShort())       // ClientType: Android
        buf.putShort(0.toShort())       // Min version
        buf.putShort(2.toShort())       // Max version
        return buf.array()
    }

    fun buildPowerOnPacket(liveId: String): ByteArray {
        val liveBytes = liveId.toByteArray(Charsets.UTF_8)
        val unprotectedLen = 2 + liveBytes.size + 1
        val buf = ByteBuffer.allocate(6 + unprotectedLen).order(ByteOrder.BIG_ENDIAN)
        buf.putShort(0xDD02.toShort()) // Power On Request
        buf.putShort(unprotectedLen.toShort())
        buf.putShort(2.toShort())      // Version = 2
        XboxPacketUtil.writeSgString(buf, liveId)
        return buf.array()
    }

    fun parseDiscoveryResponse(host: String, data: ByteArray, length: Int): XboxDiscoveredConsole? {
        if (length < 16) return null
        val buf = ByteBuffer.wrap(data, 0, length).order(ByteOrder.BIG_ENDIAN)
        val pktType = buf.short.toInt() and 0xFFFF
        if (pktType != 0xDD01) return null
        val unprotectedLen = buf.short.toInt() and 0xFFFF
        buf.short // version
        if (buf.remaining() < minOf(unprotectedLen, 10)) return null

        val flags = buf.int
        buf.short // client type
        val name = XboxPacketUtil.readSgString(buf)
        val uuid = XboxPacketUtil.readSgString(buf)
        if (buf.remaining() < 6) return null
        buf.int // lastError
        val certLen = buf.short.toInt() and 0xFFFF
        if (certLen <= 0 || buf.remaining() < certLen) return null
        val certBytes = ByteArray(certLen)
        buf.get(certBytes)

        val cert = runCatching {
            CertificateFactory.getInstance("X.509")
                .generateCertificate(ByteArrayInputStream(certBytes)) as X509Certificate
        }.getOrNull() ?: return null

        val liveId = extractLiveId(cert) ?: return null
        return XboxDiscoveredConsole(
            host = host,
            name = name.ifBlank { "Xbox" },
            uuid = uuid,
            liveId = liveId,
            flags = flags,
            certificate = cert
        )
    }

    private fun extractLiveId(cert: X509Certificate): String? {
        val dn = cert.subjectX500Principal?.name ?: return null
        for (part in dn.split(",")) {
            val trimmed = part.trim()
            if (trimmed.startsWith("CN=", ignoreCase = true)) {
                return trimmed.substring(3).trim()
            }
        }
        return null
    }

    fun discover(
        knownHosts: List<String> = emptyList(),
        timeoutMs: Int = 2500,
        onFound: (XboxDiscoveredConsole) -> Unit
    ) {
        val seen = HashSet<String>()
        DatagramSocket().use { socket ->
            socket.broadcast = true
            socket.soTimeout = 350

            val req = buildDiscoveryRequest()
            val targets = buildList {
                add("255.255.255.255")
                add("239.255.255.250")
                addAll(knownHosts.filter { it.isNotBlank() }.distinct())
            }

            for (target in targets) {
                runCatching {
                    val addr = InetAddress.getByName(target)
                    socket.send(DatagramPacket(req, req.size, addr, PORT))
                }
            }

            val deadline = System.currentTimeMillis() + timeoutMs
            val recvBuf = ByteArray(4096)
            while (System.currentTimeMillis() < deadline) {
                try {
                    val packet = DatagramPacket(recvBuf, recvBuf.size)
                    socket.receive(packet)
                    val host = packet.address.hostAddress ?: continue
                    val parsed = parseDiscoveryResponse(host, packet.data, packet.length) ?: continue
                    if (seen.add(host)) {
                        onFound(parsed)
                    }
                } catch (_: SocketTimeoutException) {
                    // keep waiting until deadline
                } catch (_: Exception) {
                    break
                }
            }
        }
    }

    fun powerOn(liveId: String, host: String? = null) {
        if (liveId.isBlank()) return
        val pkt = buildPowerOnPacket(liveId)
        DatagramSocket().use { socket ->
            socket.broadcast = true
            val targets = buildList {
                if (!host.isNullOrBlank()) add(host)
                add("255.255.255.255")
                add("239.255.255.250")
            }.distinct()
            repeat(3) {
                for (target in targets) {
                    runCatching {
                        val addr = InetAddress.getByName(target)
                        socket.send(DatagramPacket(pkt, pkt.size, addr, PORT))
                    }
                }
                Thread.sleep(150)
            }
        }
    }
}

class XboxRemoteClient(
    private val onStatus: (String) -> Unit,
    private val onConnected: (Boolean) -> Unit,
    private val onMediaState: (XboxMediaState) -> Unit = {},
    private val onLiveId: (String) -> Unit = {}
) {
    companion object {
        private const val TAG = "XboxSmartGlass"
        private const val PORT = 5050

        private val GUID_SYSTEM_INPUT = UUID.fromString("fa20b8ca-66fb-46e0-adb6-0b978a59d35f")
        private val GUID_SYSTEM_MEDIA = UUID.fromString("48a9ca24-eb6d-4e12-8c43-d57469edd3cd")
        private val GUID_SYSTEM_TV_REMOTE = UUID.fromString("d451e3b3-60bb-4c71-b3db-f994b1aca3a7")

        private const val MSG_ACK = 0x01
        private const val MSG_LOCAL_JOIN = 0x03
        private const val MSG_JSON = 0x1C
        private const val MSG_CONSOLE_STATUS = 0x1E
        private const val MSG_CHANNEL_START_REQ = 0x26
        private const val MSG_CHANNEL_START_RESP = 0x27
        private const val MSG_POWER_OFF = 0x39
        private const val MSG_MEDIA_CONTROLLER_REMOVED = 0xF00
        private const val MSG_MEDIA_COMMAND = 0xF01
        private const val MSG_MEDIA_STATE = 0xF03
        private const val MSG_GAMEPAD = 0xF0A
    }

    private var socket: DatagramSocket? = null
    private var crypto: XboxCrypto? = null
    private var targetHost: String = ""
    private var liveId: String = ""
    private var participantId: Int = 0
    private val sequence = AtomicInteger(1)
    private val channelReqId = AtomicInteger(1)
    private val mediaReqId = AtomicLong(1L)
    private val running = AtomicBoolean(false)
    private val connecting = AtomicBoolean(false)
    private val connectedFlag = AtomicBoolean(false)

    private val channelIds = ConcurrentHashMap<UUID, Long>()
    private val reqToGuid = ConcurrentHashMap<Int, UUID>()
    @Volatile
    private var activeMediaTitleId: Long = 0L

    fun isConnecting(): Boolean = connecting.get()

    fun connect(
        host: String,
        savedLiveId: String? = null,
        userhash: String = "",
        xstsToken: String = "",
        authSupplier: (() -> XboxAuthState?)? = null
    ) {
        if (connecting.getAndSet(true)) return
        disconnectInternal()
        targetHost = host
        if (!savedLiveId.isNullOrBlank()) liveId = savedLiveId
        onStatus("Discovering Xbox…")

        Thread({
            try {
                var effectiveHash = userhash
                var effectiveToken = xstsToken
                if ((effectiveHash.isBlank() || effectiveToken.isBlank()) && authSupplier != null) {
                    onStatus("Refreshing Xbox sign-in…")
                    val auth = authSupplier.invoke()
                    if (auth != null) {
                        effectiveHash = auth.userhash
                        effectiveToken = auth.xstsToken
                    }
                }

                var discovered: XboxDiscoveredConsole? = null
                XboxDiscovery.discover(knownHosts = listOf(host), timeoutMs = 2000) { console ->
                    if (console.host == host || discovered == null) {
                        discovered = console
                    }
                }

                val console = discovered
                if (console == null) {
                    connecting.set(false)
                    onConnected(false)
                    onStatus("Xbox is asleep or unreachable • Tap Power to wake")
                    return@Thread
                }

                liveId = console.liveId
                onLiveId(console.liveId)

                val ecPub = console.certificate.publicKey as? ECPublicKey
                if (ecPub == null) {
                    connecting.set(false)
                    onConnected(false)
                    onStatus("Unsupported Xbox certificate key")
                    return@Thread
                }

                val ctx = XboxCrypto.fromConsolePublicKey(ecPub)
                crypto = ctx

                val sock = DatagramSocket()
                sock.soTimeout = 1000
                sock.connect(InetSocketAddress(host, PORT))
                socket = sock

                onStatus("Handshaking…")
                val sgUuid = UUID.randomUUID()
                val connectPackets = buildConnectRequests(ctx, sgUuid, effectiveHash, effectiveToken)
                for (pkt in connectPackets) {
                    sock.send(DatagramPacket(pkt, pkt.size))
                }

                val respBuf = ByteArray(4096)
                var connectOk = false
                val deadline = System.currentTimeMillis() + 3500
                while (System.currentTimeMillis() < deadline) {
                    try {
                        val respPkt = DatagramPacket(respBuf, respBuf.size)
                        sock.receive(respPkt)
                        val raw = respPkt.data.copyOfRange(0, respPkt.length)
                        if (raw.size >= 8 && ((raw[0].toInt() and 0xFF) shl 8 or (raw[1].toInt() and 0xFF)) == 0xCC01) {
                            val result = parseConnectResponse(ctx, raw)
                            if (result != null) {
                                val (resCode, partId) = result
                                if (resCode == 0) {
                                    participantId = partId
                                    connectOk = true
                                    break
                                } else {
                                    connecting.set(false)
                                    onConnected(false)
                                    onStatus(connectErrorLabel(resCode))
                                    disconnectInternal()
                                    return@Thread
                                }
                            }
                        }
                    } catch (_: SocketTimeoutException) {
                        // keep waiting
                    }
                }

                if (!connectOk) {
                    connecting.set(false)
                    onConnected(false)
                    onStatus("Xbox did not respond • Check Remote features")
                    disconnectInternal()
                    return@Thread
                }

                sequence.set(1)
                channelIds.clear()
                reqToGuid.clear()
                running.set(true)
                connectedFlag.set(true)
                connecting.set(false)
                onConnected(true)
                onStatus("Connected • ${console.name}")

                startReceiveLoop(sock, ctx)
                startHeartbeatLoop()

                sendLocalJoin()
                openChannel(GUID_SYSTEM_INPUT)
                openChannel(GUID_SYSTEM_MEDIA)
                openChannel(GUID_SYSTEM_TV_REMOTE)
            } catch (e: Exception) {
                Log.e(TAG, "Connect failed", e)
                connecting.set(false)
                connectedFlag.set(false)
                onConnected(false)
                onStatus("Connection failed: ${e.message ?: "error"}")
                disconnectInternal()
            }
        }, "Xbox-Connect").start()
    }

    private fun connectErrorLabel(code: Int): String = when (code) {
        1 -> "Connection pending"
        3 -> "Enable 'Allow connections from any device' on Xbox"
        4 -> "Xbox device limit exceeded"
        5 -> "Enable Remote features in Xbox Settings"
        6 -> "Xbox sign-in required or expired (Code 6)"
        9 -> "Xbox requires sign-in"
        else -> "Xbox refused connection (code $code)"
    }

    internal fun buildConnectRequests(
        ctx: XboxCrypto,
        sgUuid: UUID,
        userhash: String,
        xstsToken: String
    ): List<ByteArray> {
        val dummyUnprotectedLen = 16 + 2 + ctx.publicKeyBytes.size + 16
        val dummyProtectedLen = 18 // empty userhash(3) + empty jwt(3) + 3*uint32(12)
        val maxAuthChars = 1024 - (dummyUnprotectedLen + dummyProtectedLen)
        val totalAuthLen = userhash.length + xstsToken.length

        if (totalAuthLen <= maxAuthChars) {
            val iv = ByteArray(16).also { SecureRandom().nextBytes(it) }
            return listOf(buildConnectRequestFragment(ctx, sgUuid, iv, userhash, xstsToken, 0, 0, 1))
        }

        val fragments = ((totalAuthLen + maxAuthChars - 1) / maxAuthChars).coerceAtLeast(2)
        val packets = ArrayList<ByteArray>(fragments)
        var authPos = 0
        for (i in 0 until fragments) {
            var available = maxAuthChars
            val chunkHash = if (i == 0) {
                available -= userhash.length
                userhash
            } else {
                ""
            }
            val endPos = minOf(xstsToken.length, authPos + available)
            val chunkToken = xstsToken.substring(authPos, endPos)
            authPos = endPos
            val iv = ByteArray(16).also { SecureRandom().nextBytes(it) }
            packets.add(buildConnectRequestFragment(ctx, sgUuid, iv, chunkHash, chunkToken, i, 0, fragments))
        }
        return packets
    }

    private fun buildConnectRequestFragment(
        ctx: XboxCrypto,
        sgUuid: UUID,
        iv: ByteArray,
        userhash: String,
        jwt: String,
        reqNum: Int,
        groupStart: Int,
        groupEnd: Int
    ): ByteArray {
        val hashBytes = userhash.toByteArray(Charsets.UTF_8)
        val jwtBytes = jwt.toByteArray(Charsets.UTF_8)
        val protectedPlain = ByteBuffer.allocate(3 + hashBytes.size + 3 + jwtBytes.size + 12)
            .order(ByteOrder.BIG_ENDIAN).apply {
                XboxPacketUtil.writeSgString(this, userhash)
                XboxPacketUtil.writeSgString(this, jwt)
                putInt(reqNum)
                putInt(groupStart)
                putInt(groupEnd)
            }.array()

        val unprotected = ByteBuffer.allocate(16 + 2 + ctx.publicKeyBytes.size + 16)
            .order(ByteOrder.BIG_ENDIAN).apply {
                put(XboxPacketUtil.uuidToBytes(sgUuid))
                putShort(ctx.publicKeyType.toShort())
                put(ctx.publicKeyBytes)
                put(iv)
            }.array()

        val encrypted = ctx.encrypt(iv, protectedPlain)
        val header = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).apply {
            putShort(0xCC00.toShort())
            putShort(unprotected.size.toShort())
            putShort(protectedPlain.size.toShort())
            putShort(2.toShort())
        }.array()

        val body = ByteArray(header.size + unprotected.size + encrypted.size)
        System.arraycopy(header, 0, body, 0, header.size)
        System.arraycopy(unprotected, 0, body, header.size, unprotected.size)
        System.arraycopy(encrypted, 0, body, header.size + unprotected.size, encrypted.size)

        val mac = ctx.hmac(body)
        return body + mac
    }

    private fun parseConnectResponse(ctx: XboxCrypto, packet: ByteArray): Pair<Int, Int>? {
        if (!ctx.verify(packet)) return null
        if (packet.size < 8 + 16 + 16 + 32) return null
        val buf = ByteBuffer.wrap(packet).order(ByteOrder.BIG_ENDIAN)
        buf.short // 0xCC01
        val unprotectedLen = buf.short.toInt() and 0xFFFF
        val protectedLen = buf.short.toInt() and 0xFFFF
        buf.short // version
        if (unprotectedLen < 16) return null
        val iv = ByteArray(16)
        buf.get(iv)
        val encStart = 8 + unprotectedLen
        val encEnd = packet.size - 32
        if (encEnd <= encStart) return null
        val decrypted = ctx.decrypt(iv, packet.copyOfRange(encStart, encEnd))
        if (decrypted.size < minOf(protectedLen, 8)) return null
        val pBuf = ByteBuffer.wrap(decrypted, 0, minOf(protectedLen, decrypted.size))
            .order(ByteOrder.BIG_ENDIAN)
        val result = pBuf.short.toInt() and 0xFFFF
        pBuf.short // pairingState
        val partId = pBuf.int
        return result to partId
    }

    private fun sendMessage(
        msgType: Int,
        payload: ByteArray,
        channelId: Long = 0L,
        needAck: Boolean = false
    ) {
        val sock = socket ?: return
        val ctx = crypto ?: return
        if (!running.get()) return

        Thread {
            runCatching {
                val seq = sequence.getAndIncrement()
                val flags = (2 shl 14) or (if (needAck) 0x2000 else 0) or (msgType and 0x0FFF)
                val header = ByteBuffer.allocate(26).order(ByteOrder.BIG_ENDIAN).apply {
                    putShort(0xD00D.toShort())
                    putShort(payload.size.toShort())
                    putInt(seq)
                    putInt(0) // target participant id
                    putInt(participantId)
                    putShort(flags.toShort())
                    putLong(channelId)
                }.array()

                val iv = ctx.generateMessageIv(header)
                val encrypted = ctx.encrypt(iv, payload)
                val body = ByteArray(header.size + encrypted.size)
                System.arraycopy(header, 0, body, 0, header.size)
                System.arraycopy(encrypted, 0, body, header.size, encrypted.size)
                val full = body + ctx.hmac(body)
                sock.send(DatagramPacket(full, full.size))
            }.onFailure {
                Log.w(TAG, "sendMessage failed: ${it.message}")
            }
        }.start()
    }

    private fun sendLocalJoin() {
        val buf = ByteBuffer.allocate(128).order(ByteOrder.BIG_ENDIAN).apply {
            putShort(8.toShort())      // ClientType: Android
            putShort(720.toShort())    // Native width
            putShort(1280.toShort())   // Native height
            putShort(160.toShort())    // DPI X
            putShort(160.toShort())    // DPI Y
            putLong(-1L)               // DeviceCapabilities: All
            putInt(151117100)          // ClientVersion
            putInt(22)                 // OS Major
            putInt(0)                  // OS Minor
            XboxPacketUtil.writeSgString(this, "UniversalRemote")
        }
        sendMessage(MSG_LOCAL_JOIN, buf.array().copyOfRange(0, buf.position()), needAck = true)
    }

    private fun openChannel(guid: UUID) {
        val reqId = channelReqId.getAndIncrement()
        reqToGuid[reqId] = guid
        val buf = ByteBuffer.allocate(28).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(reqId)
            putInt(0) // TitleId = 0 for service channels
            put(XboxPacketUtil.uuidToBytes(guid))
            putInt(0) // ActivityId = 0
        }
        sendMessage(MSG_CHANNEL_START_REQ, buf.array(), needAck = false)
    }

    private fun sendAck(seqNum: Int) {
        val buf = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(seqNum)
            putInt(1)
            putInt(seqNum)
            putInt(0)
        }
        sendMessage(MSG_ACK, buf.array(), channelId = 0L, needAck = false)
    }

    private fun startReceiveLoop(sock: DatagramSocket, ctx: XboxCrypto) {
        Thread({
            val recv = ByteArray(4096)
            while (running.get()) {
                try {
                    val pkt = DatagramPacket(recv, recv.size)
                    sock.receive(pkt)
                    val raw = pkt.data.copyOfRange(0, pkt.length)
                    if (raw.size < 26 + 32) continue
                    val type = ((raw[0].toInt() and 0xFF) shl 8) or (raw[1].toInt() and 0xFF)
                    if (type != 0xD00D) continue
                    if (!ctx.verify(raw)) continue

                    val hBuf = ByteBuffer.wrap(raw, 0, 26).order(ByteOrder.BIG_ENDIAN)
                    hBuf.short // 0xD00D
                    val protectedLen = hBuf.short.toInt() and 0xFFFF
                    val seqNum = hBuf.int
                    hBuf.int // target participant
                    hBuf.int // source participant
                    val flags = hBuf.short.toInt() and 0xFFFF
                    val channelId = hBuf.long

                    val needAck = (flags and 0x2000) != 0
                    val msgType = flags and 0x0FFF

                    if (needAck) {
                        sendAck(seqNum)
                    }

                    val encBytes = raw.copyOfRange(26, raw.size - 32)
                    if (encBytes.isEmpty()) continue
                    val iv = ctx.generateMessageIv(raw)
                    val decrypted = ctx.decrypt(iv, encBytes)
                    val payload = decrypted.copyOfRange(0, minOf(protectedLen, decrypted.size))

                    handleIncomingMessage(msgType, channelId, payload)
                } catch (_: SocketTimeoutException) {
                    // normal timeout
                } catch (e: Exception) {
                    if (running.get()) {
                        Log.w(TAG, "Receive loop ended: ${e.message}")
                    }
                    break
                }
            }
        }, "Xbox-Recv").start()
    }

    private fun handleIncomingMessage(msgType: Int, channelId: Long, payload: ByteArray) {
        val buf = ByteBuffer.wrap(payload).order(ByteOrder.BIG_ENDIAN)
        when (msgType) {
            MSG_CHANNEL_START_RESP -> {
                if (buf.remaining() < 16) return
                val reqId = buf.int
                val targetChannelId = buf.long
                val result = buf.int
                if (result == 0) {
                    reqToGuid.remove(reqId)?.let { guid ->
                        channelIds[guid] = targetChannelId
                    }
                }
            }
            MSG_MEDIA_STATE -> {
                if (buf.remaining() < 4) return
                val titleId = buf.int.toLong() and 0xFFFFFFFFL
                activeMediaTitleId = titleId
                val aumId = XboxPacketUtil.readSgString(buf)
                XboxPacketUtil.readSgString(buf) // assetId
                if (buf.remaining() < 12) return
                buf.short // mediaType
                buf.short // soundLevel
                buf.int   // enabledCommands
                val playbackStatus = buf.short.toInt() and 0xFFFF
                if (buf.remaining() >= 4 + 8 * 5 + 2) {
                    buf.float // rate
                    buf.long  // position
                    buf.long  // mediaStart
                    buf.long  // mediaEnd
                    buf.long  // minSeek
                    buf.long  // maxSeek
                    val metaCount = buf.short.toInt() and 0xFFFF
                    var title = ""
                    var subtitle = ""
                    repeat(minOf(metaCount, 20)) {
                        val k = XboxPacketUtil.readSgString(buf)
                        val v = XboxPacketUtil.readSgString(buf)
                        if (k.equals("title", ignoreCase = true)) title = v
                        if (k.equals("subtitle", ignoreCase = true) || k.equals("artist", ignoreCase = true)) subtitle = v
                    }
                    onMediaState(
                        XboxMediaState(
                            titleId = titleId,
                            aumId = aumId,
                            title = title,
                            subtitle = subtitle,
                            playbackStatus = playbackStatus
                        )
                    )
                }
            }
            MSG_MEDIA_CONTROLLER_REMOVED -> {
                activeMediaTitleId = 0L
                onMediaState(XboxMediaState())
            }
            MSG_CONSOLE_STATUS -> {
                // Keep alive / status acknowledged above
            }
        }
    }

    private fun startHeartbeatLoop() {
        Thread({
            while (running.get()) {
                try {
                    Thread.sleep(5000)
                    if (!running.get()) break
                    val buf = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN).apply {
                        putInt(0)
                        putInt(0)
                        putInt(0)
                    }
                    sendMessage(MSG_ACK, buf.array().copyOfRange(0, 12), channelId = 0L, needAck = false)
                } catch (_: InterruptedException) {
                    break
                } catch (_: Exception) {
                    // ignore
                }
            }
        }, "Xbox-Heartbeat").start()
    }

    fun pressButton(buttonMask: Int) {
        val chId = channelIds[GUID_SYSTEM_INPUT] ?: 0L
        if (chId == 0L) {
            onStatus("Input channel not ready • Reconnect")
            return
        }
        Thread {
            sendGamepadPacket(chId, buttonMask)
            Thread.sleep(45)
            sendGamepadPacket(chId, XboxGamepadButtons.CLEAR)
        }.start()
    }

    private fun sendGamepadPacket(channelId: Long, buttons: Int) {
        val buf = ByteBuffer.allocate(34).order(ByteOrder.BIG_ENDIAN).apply {
            putLong(System.currentTimeMillis())
            putShort(buttons.toShort())
            putFloat(0f) // left trigger
            putFloat(0f) // right trigger
            putFloat(0f) // left thumbstick x
            putFloat(0f) // left thumbstick y
            putFloat(0f) // right thumbstick x
            putFloat(0f) // right thumbstick y
        }
        sendMessage(MSG_GAMEPAD, buf.array(), channelId = channelId, needAck = false)
    }

    fun sendMediaCommand(command: Int) {
        val chId = channelIds[GUID_SYSTEM_MEDIA] ?: 0L
        if (chId == 0L) {
            onStatus("Media channel not ready • Reconnect")
            return
        }
        val reqId = mediaReqId.getAndIncrement()
        val buf = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN).apply {
            putLong(reqId)
            putInt(activeMediaTitleId.toInt())
            putInt(command)
        }
        sendMessage(MSG_MEDIA_COMMAND, buf.array(), channelId = chId, needAck = false)
    }

    fun sendStumpKey(buttonId: String) {
        val chId = channelIds[GUID_SYSTEM_TV_REMOTE] ?: 0L
        if (chId == 0L) {
            onStatus("TV/CEC channel not ready")
            return
        }
        val json = JSONObject()
            .put("msgid", UUID.randomUUID().toString())
            .put("request", "SendKey")
            .put("params", JSONObject().put("button_id", buttonId))
            .toString()
        val bytes = json.toByteArray(Charsets.UTF_8)
        val buf = ByteBuffer.allocate(2 + bytes.size + 1).order(ByteOrder.BIG_ENDIAN)
        XboxPacketUtil.writeSgString(buf, json)
        sendMessage(MSG_JSON, buf.array(), channelId = chId, needAck = true)
    }

    fun powerOff() {
        if (liveId.isBlank()) return
        val bytes = liveId.toByteArray(Charsets.UTF_8)
        val buf = ByteBuffer.allocate(2 + bytes.size + 1).order(ByteOrder.BIG_ENDIAN)
        XboxPacketUtil.writeSgString(buf, liveId)
        sendMessage(MSG_POWER_OFF, buf.array(), channelId = 0L, needAck = false)
        onStatus("Sent Power Off to Xbox")
    }

    fun powerOnAndConnect(
        host: String,
        knownLiveId: String,
        authSupplier: (() -> XboxAuthState?)? = null
    ) {
        val idToUse = knownLiveId.ifBlank { liveId }
        if (idToUse.isBlank()) {
            onStatus("Xbox Live ID unknown yet • Scan when Xbox is on once")
            return
        }
        onStatus("Waking Xbox…")
        Thread({
            XboxDiscovery.powerOn(idToUse, host)
            Thread.sleep(3000)
            connect(host, idToUse, authSupplier = authSupplier)
        }, "Xbox-Wake").start()
    }

    private fun disconnectInternal() {
        running.set(false)
        connectedFlag.set(false)
        runCatching { socket?.close() }
        socket = null
        channelIds.clear()
        reqToGuid.clear()
    }

    fun disconnect() {
        connecting.set(false)
        disconnectInternal()
        onConnected(false)
    }
}
