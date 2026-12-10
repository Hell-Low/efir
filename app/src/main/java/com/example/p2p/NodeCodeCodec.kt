package com.example.p2p

enum class DecodedCodeType {
    LOCAL_TCP,
    GLOBAL_MESH_TUNNEL
}

data class DecodedEndpoint(
    val host: String,
    val port: Int,
    val type: DecodedCodeType
)

object NodeCodeCodec {

    private const val CODE_LENGTH = 10
    private const val MAX_48_BIT = 0xFFFFFFFFFFFFL
    private const val GLOBAL_PREFIX = "G-"

    fun encode(ipv4: String, port: Int): String = encodeRaw(ipv4, port)

    fun encodeGlobal(publicIp: String, publicPort: Int): String {
        val raw = encodeRaw(publicIp, publicPort)
        return if (raw.isEmpty()) "" else "$GLOBAL_PREFIX$raw"
    }

    private fun encodeRaw(ipv4: String, port: Int): String {
        if (port !in 1..65535) return ""
        val parts = ipv4.trim().split(".")
        if (parts.size != 4) return ""
        val bytes = parts.map { it.toIntOrNull() ?: return "" }
        if (bytes.any { it !in 0..255 }) return ""

        val packed = ((bytes[0].toLong() shl 40)
            or (bytes[1].toLong() shl 32)
            or (bytes[2].toLong() shl 24)
            or (bytes[3].toLong() shl 16)
            or port.toLong())

        val raw = packed.toString(36).uppercase().padStart(CODE_LENGTH, '0')
        return "${raw.substring(0, 5)}-${raw.substring(5, 10)}"
    }

    fun decode(input: String): Pair<String, Int>? {
        val endpoint = decodeEndpoint(input) ?: return null
        return endpoint.host to endpoint.port
    }

    fun decodeEndpoint(input: String): DecodedEndpoint? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null

        if (trimmed.contains(":")) {
            val parts = trimmed.split(":", limit = 2)
            val host = parts[0].trim()
            val port = parts.getOrNull(1)?.trim()?.toIntOrNull()
            if (host.isNotEmpty() && port != null && port in 1..65535) {
                return DecodedEndpoint(host, port, DecodedCodeType.LOCAL_TCP)
            }
            return null
        }

        val upper = trimmed.uppercase()
        val isGlobal = upper.startsWith(GLOBAL_PREFIX) || upper.startsWith("G") && upper.replace("-", "").length == 11
        val body = if (isGlobal) {
            if (upper.startsWith(GLOBAL_PREFIX)) upper.removePrefix(GLOBAL_PREFIX)
            else upper.drop(1)
        } else {
            upper
        }

        val clean = body.replace("-", "").replace(" ", "")
        if (clean.length != CODE_LENGTH) return null
        val packed = clean.toLongOrNull(36) ?: return null
        if (packed !in 0L..MAX_48_BIT) return null

        val b0 = ((packed ushr 40) and 0xFF).toInt()
        val b1 = ((packed ushr 32) and 0xFF).toInt()
        val b2 = ((packed ushr 24) and 0xFF).toInt()
        val b3 = ((packed ushr 16) and 0xFF).toInt()
        val port = (packed and 0xFFFF).toInt()
        if (port !in 1..65535) return null

        return DecodedEndpoint(
            host = "$b0.$b1.$b2.$b3",
            port = port,
            type = if (isGlobal) DecodedCodeType.GLOBAL_MESH_TUNNEL else DecodedCodeType.LOCAL_TCP
        )
    }
}
