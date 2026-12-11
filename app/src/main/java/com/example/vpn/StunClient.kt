package com.example.vpn

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import java.security.SecureRandom

data class StunEndpoint(
    val publicIp: String,
    val publicPort: Int
)

object StunClient {

    private const val STUN_BINDING_REQUEST: Short = 0x0001
    private const val STUN_BINDING_RESPONSE: Short = 0x0101
    private const val STUN_MAGIC_COOKIE: Int = 0x2112A442
    private const val ATTR_MAPPED_ADDRESS = 0x0001
    private const val ATTR_XOR_MAPPED_ADDRESS = 0x0020
    private val random = SecureRandom()

    val STUN_SERVERS = listOf(
        "stun.l.google.com" to 19302,
        "stun1.l.google.com" to 19302,
        "stun.cloudflare.com" to 3478
    )

    fun isBindingResponse(data: ByteArray, length: Int): Boolean {
        if (length < 20) return false
        return data[0] == 0x01.toByte() &&
            data[1] == 0x01.toByte() &&
            data[4] == 0x21.toByte() &&
            data[5] == 0x12.toByte() &&
            data[6] == 0xA4.toByte() &&
            data[7] == 0x42.toByte()
    }

    fun buildBindingRequest(transactionId: ByteArray): ByteArray {
        require(transactionId.size == 12)
        val buffer = ByteBuffer.allocate(20)
        buffer.putShort(STUN_BINDING_REQUEST)
        buffer.putShort(0) // message length
        buffer.putInt(STUN_MAGIC_COOKIE)
        buffer.put(transactionId)
        return buffer.array()
    }

    fun parseBindingResponse(
        data: ByteArray,
        length: Int,
        expectedTxId: ByteArray
    ): StunEndpoint? {
        if (length < 20) return null
        val buf = ByteBuffer.wrap(data, 0, length)
        val msgType = buf.getShort()
        val msgLen = buf.getShort().toInt() and 0xFFFF
        val magic = buf.getInt()
        if (msgType != STUN_BINDING_RESPONSE || magic != STUN_MAGIC_COOKIE) return null

        val txId = ByteArray(12)
        buf.get(txId)
        if (!txId.contentEquals(expectedTxId)) return null

        val endLimit = (20 + msgLen).coerceAtMost(length)
        while (buf.position() + 4 <= endLimit) {
            val attrType = buf.getShort().toInt() and 0xFFFF
            val attrLen = buf.getShort().toInt() and 0xFFFF
            if (buf.position() + attrLen > endLimit) break

            if ((attrType == ATTR_XOR_MAPPED_ADDRESS || attrType == ATTR_MAPPED_ADDRESS) && attrLen >= 8) {
                val reserved = buf.get()
                val family = buf.get().toInt() and 0xFF
                if (family == 0x01) { // IPv4
                    val rawPort = buf.getShort().toInt() and 0xFFFF
                    val rawIp = buf.getInt()
                    val port: Int
                    val ipInt: Int
                    if (attrType == ATTR_XOR_MAPPED_ADDRESS) {
                        port = rawPort xor (STUN_MAGIC_COOKIE ushr 16)
                        ipInt = rawIp xor STUN_MAGIC_COOKIE
                    } else {
                        port = rawPort
                        ipInt = rawIp
                    }
                    val ipStr = "${(ipInt ushr 24) and 0xFF}.${(ipInt ushr 16) and 0xFF}.${(ipInt ushr 8) and 0xFF}.${ipInt and 0xFF}"
                    if (port in 1..65535) {
                        return StunEndpoint(ipStr, port)
                    }
                } else {
                    buf.position(buf.position() + attrLen - 2)
                }
            } else {
                buf.position(buf.position() + attrLen)
            }
            val pad = (4 - (attrLen % 4)) % 4
            if (buf.position() + pad <= endLimit) {
                buf.position(buf.position() + pad)
            }
        }
        return null
    }

    fun discoverPublicEndpoint(socket: DatagramSocket): StunEndpoint? {
        val txId = ByteArray(12)
        random.nextBytes(txId)
        val req = buildBindingRequest(txId)
        val prevTimeout = runCatching { socket.soTimeout }.getOrDefault(0)

        return try {
            socket.soTimeout = 1800
            for ((host, port) in STUN_SERVERS) {
                val result = runCatching {
                    val addr = InetAddress.getByName(host)
                    socket.send(DatagramPacket(req, req.size, addr, port))
                    val respBuf = ByteArray(512)
                    val respPacket = DatagramPacket(respBuf, respBuf.size)
                    val deadline = System.currentTimeMillis() + 1800L
                    while (System.currentTimeMillis() < deadline) {
                        socket.receive(respPacket)
                        val parsed = parseBindingResponse(respBuf, respPacket.length, txId)
                        if (parsed != null) return@runCatching parsed
                    }
                    null
                }.getOrNull()
                if (result != null) return result
            }
            null
        } finally {
            runCatching { socket.soTimeout = prevTimeout }
        }
    }
}
