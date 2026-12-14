package com.example.vpn

object MeshBroadcastPacketHelper {

    private const val IP_PROTO_UDP = 17
    private val IGNORED_OS_UDP_PORTS = setOf(67, 68, 137, 138)

    fun isBroadcastOrMulticastAddress(packet: ByteArray, dstOffset: Int = 16): Boolean {
        if (packet.size < dstOffset + 4) return false
        val b0 = packet[dstOffset].toInt() and 0xFF
        val b1 = packet[dstOffset + 1].toInt() and 0xFF
        val b2 = packet[dstOffset + 2].toInt() and 0xFF
        val b3 = packet[dstOffset + 3].toInt() and 0xFF

        if (b0 == 255 && b1 == 255 && b2 == 255 && b3 == 255) return true
        if (b0 == 10 && b1 == 77 && b2 == 255 && b3 == 255) return true
        return (b0 and 0xF0) == 0xE0 // 224.0.0.0/4 multicast
    }

    fun shouldForwardDiscoveryPacket(packet: ByteArray, length: Int): Boolean {
        if (length < 28 || length > packet.size) return false
        val version = (packet[0].toInt() ushr 4) and 0x0F
        if (version != 4) return false

        val ihl = (packet[0].toInt() and 0x0F) * 4
        if (ihl < 20 || length < ihl + 8) return false

        val proto = packet[9].toInt() and 0xFF
        if (proto != IP_PROTO_UDP) return false

        if (!isBroadcastOrMulticastAddress(packet, 16)) return false

        val dstPort = ((packet[ihl + 2].toInt() and 0xFF) shl 8) or
            (packet[ihl + 3].toInt() and 0xFF)
        if (dstPort in IGNORED_OS_UDP_PORTS) return false

        return true
    }

    fun rewriteForLocalTun(
        packet: ByteArray,
        length: Int,
        senderMeshIp: String,
        localMeshIp: String
    ): ByteArray? {
        if (length < 28 || length > packet.size) return null
        val version = (packet[0].toInt() ushr 4) and 0x0F
        if (version != 4) return null

        val ihl = (packet[0].toInt() and 0x0F) * 4
        if (ihl < 20 || length < ihl + 8) return null
        if ((packet[9].toInt() and 0xFF) != IP_PROTO_UDP) return null

        val srcBytes = MeshCrypto.ipStringToBytes(senderMeshIp) ?: return null
        val dstBytes = MeshCrypto.ipStringToBytes(localMeshIp) ?: return null

        val out = packet.copyOf(length)
        System.arraycopy(srcBytes, 0, out, 12, 4)
        System.arraycopy(dstBytes, 0, out, 16, 4)

        // Recompute IPv4 header checksum
        out[10] = 0
        out[11] = 0
        val ipSum = onesComplementChecksum(out, 0, ihl)
        out[10] = ((ipSum ushr 8) and 0xFF).toByte()
        out[11] = (ipSum and 0xFF).toByte()

        // Recompute UDP checksum over IPv4 pseudo-header + UDP segment
        val udpDeclaredLen = ((out[ihl + 4].toInt() and 0xFF) shl 8) or
            (out[ihl + 5].toInt() and 0xFF)
        val udpLen = udpDeclaredLen.coerceIn(8, length - ihl)
        out[ihl + 6] = 0
        out[ihl + 7] = 0

        var sum = 0L
        sum += word16(srcBytes[0], srcBytes[1])
        sum += word16(srcBytes[2], srcBytes[3])
        sum += word16(dstBytes[0], dstBytes[1])
        sum += word16(dstBytes[2], dstBytes[3])
        sum += IP_PROTO_UDP.toLong()
        sum += udpLen.toLong()
        sum += sum16BitWords(out, ihl, udpLen)

        var udpChecksum = foldAndInvert(sum)
        if (udpChecksum == 0) {
            udpChecksum = 0xFFFF
        }
        out[ihl + 6] = ((udpChecksum ushr 8) and 0xFF).toByte()
        out[ihl + 7] = (udpChecksum and 0xFF).toByte()

        return out
    }

    internal fun computeIpv4HeaderChecksum(packet: ByteArray, ihl: Int): Int {
        return onesComplementChecksum(packet, 0, ihl)
    }

    private fun onesComplementChecksum(data: ByteArray, offset: Int, length: Int): Int {
        val sum = sum16BitWords(data, offset, length)
        return foldAndInvert(sum)
    }

    private fun sum16BitWords(data: ByteArray, offset: Int, length: Int): Long {
        var sum = 0L
        var i = 0
        while (i + 1 < length) {
            sum += word16(data[offset + i], data[offset + i + 1])
            i += 2
        }
        if (i < length) {
            sum += ((data[offset + i].toInt() and 0xFF) shl 8).toLong()
        }
        return sum
    }

    private fun word16(hi: Byte, lo: Byte): Long {
        return (((hi.toInt() and 0xFF) shl 8) or (lo.toInt() and 0xFF)).toLong()
    }

    private fun foldAndInvert(initialSum: Long): Int {
        var sum = initialSum
        while ((sum ushr 16) != 0L) {
            sum = (sum and 0xFFFFL) + (sum ushr 16)
        }
        return (sum.toInt().inv()) and 0xFFFF
    }
}
