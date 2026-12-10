package com.example.vpn

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object MeshCrypto {

    private const val AES_GCM = "AES/GCM/NoPadding"
    private const val IV_LENGTH = 12
    private const val TAG_LENGTH_BITS = 128
    private val secureRandom = SecureRandom()

    fun deriveMeshIp(nodeId: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(nodeId.toByteArray(Charsets.UTF_8))
        val octet3 = (digest[0].toInt() and 0xFF) % 253 + 1
        val octet4 = (digest[1].toInt() and 0xFF) % 253 + 1
        return "10.77.$octet3.$octet4"
    }

    fun ipStringToBytes(ip: String): ByteArray? {
        val parts = ip.trim().split(".")
        if (parts.size != 4) return null
        val out = ByteArray(4)
        for (i in 0 until 4) {
            val v = parts[i].toIntOrNull() ?: return null
            if (v !in 0..255) return null
            out[i] = v.toByte()
        }
        return out
    }

    fun bytesToIpString(bytes: ByteArray, offset: Int = 0): String {
        val b0 = bytes[offset].toInt() and 0xFF
        val b1 = bytes[offset + 1].toInt() and 0xFF
        val b2 = bytes[offset + 2].toInt() and 0xFF
        val b3 = bytes[offset + 3].toInt() and 0xFF
        return "$b0.$b1.$b2.$b3"
    }

    fun deriveKey(passphrase: String): SecretKey {
        val normalized = passphrase.ifBlank { DEFAULT_PASSPHRASE }
        val hash = MessageDigest.getInstance("SHA-256")
            .digest("ether-mesh-v1:$normalized".toByteArray(Charsets.UTF_8))
        return SecretKeySpec(hash, "AES")
    }

    fun encrypt(plaintext: ByteArray, length: Int, key: SecretKey): ByteArray {
        val iv = ByteArray(IV_LENGTH)
        secureRandom.nextBytes(iv)
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_LENGTH_BITS, iv))
        val ciphertext = cipher.doFinal(plaintext, 0, length)
        val output = ByteArray(IV_LENGTH + ciphertext.size)
        System.arraycopy(iv, 0, output, 0, IV_LENGTH)
        System.arraycopy(ciphertext, 0, output, IV_LENGTH, ciphertext.size)
        return output
    }

    fun decrypt(packet: ByteArray, offset: Int, length: Int, key: SecretKey): ByteArray? {
        if (length <= IV_LENGTH + 16) return null
        return runCatching {
            val iv = packet.copyOfRange(offset, offset + IV_LENGTH)
            val cipher = Cipher.getInstance(AES_GCM)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_LENGTH_BITS, iv))
            cipher.doFinal(packet, offset + IV_LENGTH, length - IV_LENGTH)
        }.getOrNull()
    }

    const val DEFAULT_PASSPHRASE = "Эфир-Открытая-Меш-Сеть"
}
