package com.example.p2p

import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class PeerE2eeSession(
    val peerId: String,
    val peerPublicKeyB64: String,
    val messageKey: SecretKey,
    val callKey: SecretKey,
    val safetyFingerprint: String
)

class PeerE2eeManager {

    private val keyPair: KeyPair = PeerE2eeCrypto.generateEcKeyPair()
    private val localPublicBytes: ByteArray = keyPair.public.encoded
    val localPublicKeyB64: String = PeerE2eeCrypto.encodeBase64(localPublicBytes)

    private val sessions = ConcurrentHashMap<String, PeerE2eeSession>()

    fun registerPeerPublicKey(peerId: String, remotePubKeyB64: String): PeerE2eeSession? {
        if (peerId.isBlank() || remotePubKeyB64.isBlank()) return null
        val existing = sessions[peerId]
        if (existing != null && existing.peerPublicKeyB64 == remotePubKeyB64) {
            return existing
        }

        val remoteBytes = PeerE2eeCrypto.decodeBase64(remotePubKeyB64) ?: return null
        val remotePubKey = PeerE2eeCrypto.decodeEcPublicKey(remoteBytes) ?: return null
        val sharedSecret = PeerE2eeCrypto.computeEcdhSecret(keyPair.private, remotePubKey) ?: return null

        val (firstPub, secondPub) = orderByteArrays(localPublicBytes, remoteBytes)
        val messageKey = PeerE2eeCrypto.deriveAesKey("ether-e2ee-msg-v1", firstPub, secondPub, sharedSecret)
        val callKey = PeerE2eeCrypto.deriveAesKey("ether-e2ee-call-v1", firstPub, secondPub, sharedSecret)
        val fingerprint = PeerE2eeCrypto.deriveSafetyFingerprint(firstPub, secondPub)

        val session = PeerE2eeSession(
            peerId = peerId,
            peerPublicKeyB64 = remotePubKeyB64,
            messageKey = messageKey,
            callKey = callKey,
            safetyFingerprint = fingerprint
        )
        sessions[peerId] = session
        return session
    }

    fun getSession(peerId: String): PeerE2eeSession? = sessions[peerId]

    fun hasSessionKey(peerId: String): Boolean = sessions.containsKey(peerId)

    fun encryptStringForPeer(peerId: String, plaintext: String): String? {
        val session = sessions[peerId] ?: return null
        val plainBytes = plaintext.toByteArray(Charsets.UTF_8)
        val encrypted = PeerE2eeCrypto.encryptBytes(plainBytes, plainBytes.size, session.messageKey)
        return PeerE2eeCrypto.encodeBase64(encrypted)
    }

    fun decryptStringFromPeer(peerId: String, cipherB64: String): String? {
        val session = sessions[peerId] ?: return null
        val raw = PeerE2eeCrypto.decodeBase64(cipherB64) ?: return null
        val plain = PeerE2eeCrypto.decryptBytes(raw, 0, raw.size, session.messageKey) ?: return null
        return String(plain, Charsets.UTF_8)
    }

    private fun orderByteArrays(a: ByteArray, b: ByteArray): Pair<ByteArray, ByteArray> {
        val minLen = minOf(a.size, b.size)
        for (i in 0 until minLen) {
            val av = a[i].toInt() and 0xFF
            val bv = b[i].toInt() and 0xFF
            if (av != bv) {
                return if (av < bv) a to b else b to a
            }
        }
        return if (a.size <= b.size) a to b else b to a
    }
}

object PeerE2eeCrypto {

    private const val EC_CURVE = "secp256r1"
    private const val AES_GCM = "AES/GCM/NoPadding"
    private const val IV_LENGTH = 12
    private const val TAG_LENGTH_BITS = 128

    private val threadLocalRandom = ThreadLocal.withInitial { SecureRandom() }
    private val threadLocalGcmCipher = ThreadLocal.withInitial { Cipher.getInstance(AES_GCM) }
    private val threadLocalSha256 = ThreadLocal.withInitial { MessageDigest.getInstance("SHA-256") }

    fun generateEcKeyPair(): KeyPair {
        val gen = KeyPairGenerator.getInstance("EC")
        gen.initialize(ECGenParameterSpec(EC_CURVE), threadLocalRandom.get()!!)
        return gen.generateKeyPair()
    }

    fun decodeEcPublicKey(x509Bytes: ByteArray): PublicKey? {
        return runCatching {
            KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(x509Bytes))
        }.getOrNull()
    }

    fun computeEcdhSecret(privateKey: java.security.PrivateKey, remotePublic: PublicKey): ByteArray? {
        return runCatching {
            val ka = KeyAgreement.getInstance("ECDH")
            ka.init(privateKey)
            ka.doPhase(remotePublic, true)
            ka.generateSecret()
        }.getOrNull()
    }

    fun deriveAesKey(
        domain: String,
        firstPub: ByteArray,
        secondPub: ByteArray,
        sharedSecret: ByteArray
    ): SecretKey {
        val md = threadLocalSha256.get()!!.apply { reset() }
        md.update(domain.toByteArray(Charsets.UTF_8))
        md.update(0.toByte())
        md.update(firstPub)
        md.update(0.toByte())
        md.update(secondPub)
        md.update(0.toByte())
        md.update(sharedSecret)
        return SecretKeySpec(md.digest(), "AES")
    }

    fun deriveSafetyFingerprint(firstPub: ByteArray, secondPub: ByteArray): String {
        val md = threadLocalSha256.get()!!.apply { reset() }
        md.update("ether-e2ee-fp-v1".toByteArray(Charsets.UTF_8))
        md.update(firstPub)
        md.update(secondPub)
        val digest = md.digest()
        val hex = buildString(12) {
            for (i in 0 until 6) {
                val v = digest[i].toInt() and 0xFF
                append(HEX_CHARS[v ushr 4])
                append(HEX_CHARS[v and 0x0F])
            }
        }
        return "${hex.substring(0, 4)}-${hex.substring(4, 8)}-${hex.substring(8, 12)}"
    }

    fun encryptBytes(plaintext: ByteArray, length: Int, key: SecretKey): ByteArray {
        val iv = ByteArray(IV_LENGTH)
        threadLocalRandom.get()!!.nextBytes(iv)
        val cipher = threadLocalGcmCipher.get()!!
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_LENGTH_BITS, iv))
        val ciphertext = cipher.doFinal(plaintext, 0, length)
        val output = ByteArray(IV_LENGTH + ciphertext.size)
        System.arraycopy(iv, 0, output, 0, IV_LENGTH)
        System.arraycopy(ciphertext, 0, output, IV_LENGTH, ciphertext.size)
        return output
    }

    fun decryptBytes(packet: ByteArray, offset: Int, length: Int, key: SecretKey): ByteArray? {
        if (length <= IV_LENGTH + 16) return null
        return runCatching {
            val cipher = threadLocalGcmCipher.get()!!
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_LENGTH_BITS, packet, offset, IV_LENGTH))
            cipher.doFinal(packet, offset + IV_LENGTH, length - IV_LENGTH)
        }.getOrNull()
    }

    private const val BASE64_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private val HEX_CHARS = "0123456789ABCDEF".toCharArray()
    private val BASE64_DECODE_TABLE = IntArray(256) { -1 }.apply {
        for (i in BASE64_ALPHABET.indices) {
            this[BASE64_ALPHABET[i].code] = i
        }
    }

    fun encodeBase64(data: ByteArray): String {
        if (data.isEmpty()) return ""
        val out = StringBuilder(((data.size + 2) / 3) * 4)
        var i = 0
        while (i < data.size) {
            val b0 = data[i].toInt() and 0xFF
            val hasB1 = i + 1 < data.size
            val hasB2 = i + 2 < data.size
            val b1 = if (hasB1) data[i + 1].toInt() and 0xFF else 0
            val b2 = if (hasB2) data[i + 2].toInt() and 0xFF else 0

            val triple = (b0 shl 16) or (b1 shl 8) or b2
            out.append(BASE64_ALPHABET[(triple ushr 18) and 0x3F])
            out.append(BASE64_ALPHABET[(triple ushr 12) and 0x3F])
            out.append(if (hasB1) BASE64_ALPHABET[(triple ushr 6) and 0x3F] else '=')
            out.append(if (hasB2) BASE64_ALPHABET[triple and 0x3F] else '=')
            i += 3
        }
        return out.toString()
    }

    fun decodeBase64(input: String): ByteArray? {
        val clean = input.trim()
        if (clean.isEmpty()) return ByteArray(0)
        if (clean.length % 4 != 0) return null

        val padding = when {
            clean.endsWith("==") -> 2
            clean.endsWith("=") -> 1
            else -> 0
        }
        val outLen = (clean.length / 4) * 3 - padding
        val out = ByteArray(outLen)
        var outIdx = 0
        var i = 0
        while (i < clean.length) {
            val c0 = charToVal(clean[i]) ?: return null
            val c1 = charToVal(clean[i + 1]) ?: return null
            val c2 = if (clean[i + 2] == '=') 0 else (charToVal(clean[i + 2]) ?: return null)
            val c3 = if (clean[i + 3] == '=') 0 else (charToVal(clean[i + 3]) ?: return null)

            val triple = (c0 shl 18) or (c1 shl 12) or (c2 shl 6) or c3
            if (outIdx < outLen) out[outIdx++] = ((triple ushr 16) and 0xFF).toByte()
            if (outIdx < outLen) out[outIdx++] = ((triple ushr 8) and 0xFF).toByte()
            if (outIdx < outLen) out[outIdx++] = (triple and 0xFF).toByte()
            i += 4
        }
        return out
    }

    private fun charToVal(c: Char): Int? {
        val code = c.code
        if (code !in 0..255) return null
        val v = BASE64_DECODE_TABLE[code]
        return if (v >= 0) v else null
    }
}
