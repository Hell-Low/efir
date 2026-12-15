package com.example.data

import com.example.model.ChatMessage
import com.example.model.GroupRoom
import com.example.model.MessageMediaType
import com.example.model.PeerConnectionState
import com.example.model.PeerNode
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class EtherBackupBundle(
    val exportedAt: Long,
    val nodeDisplayName: String,
    val peers: List<PeerNode>,
    val groups: List<GroupRoom>,
    val messages: List<ChatMessage>
)

object LocalBackupManager {

    private val MAGIC = byteArrayOf('E'.code.toByte(), 'F'.code.toByte(), 'B'.code.toByte(), 'K'.code.toByte(), 1)
    private const val SALT_LEN = 16
    private const val IV_LEN = 12
    private const val TAG_BITS = 128
    private const val ITERATIONS = 30_000

    fun encryptBackup(
        password: String,
        bundle: EtherBackupBundle
    ): ByteArray {
        require(password.length >= 4) { "Password too short" }
        val jsonBytes = serializeBundle(bundle).toByteArray(Charsets.UTF_8)
        val salt = ByteArray(SALT_LEN).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(IV_LEN).also { SecureRandom().nextBytes(it) }
        val key = deriveBackupKey(password, salt)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        val ciphertext = cipher.doFinal(jsonBytes)

        return ByteBuffer.allocate(MAGIC.size + SALT_LEN + IV_LEN + ciphertext.size).apply {
            put(MAGIC)
            put(salt)
            put(iv)
            put(ciphertext)
        }.array()
    }

    fun decryptBackup(
        password: String,
        encryptedBytes: ByteArray
    ): EtherBackupBundle? {
        val headerSize = MAGIC.size + SALT_LEN + IV_LEN
        if (encryptedBytes.size <= headerSize + 16) return null
        for (i in MAGIC.indices) {
            if (encryptedBytes[i] != MAGIC[i]) return null
        }
        val salt = encryptedBytes.copyOfRange(MAGIC.size, MAGIC.size + SALT_LEN)
        val iv = encryptedBytes.copyOfRange(MAGIC.size + SALT_LEN, headerSize)
        val ciphertextLen = encryptedBytes.size - headerSize
        val key = deriveBackupKey(password, salt)

        val plainBytes = runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            cipher.doFinal(encryptedBytes, headerSize, ciphertextLen)
        }.getOrNull() ?: return null

        return deserializeBundle(String(plainBytes, Charsets.UTF_8))
    }

    private fun deriveBackupKey(password: String, salt: ByteArray): SecretKey {
        val spec = PBEKeySpec(password.toCharArray(), salt, ITERATIONS, 256)
        val raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return SecretKeySpec(raw, "AES")
    }

    private fun serializeBundle(bundle: EtherBackupBundle): String {
        val root = JSONObject().apply {
            put("version", 1)
            put("exportedAt", bundle.exportedAt)
            put("nodeDisplayName", bundle.nodeDisplayName)
            put("peers", JSONArray().apply {
                bundle.peers.forEach { p ->
                    put(JSONObject().apply {
                        put("id", p.id)
                        put("displayName", p.displayName)
                        put("host", p.host)
                        put("tcpPort", p.tcpPort)
                        put("udpPort", p.udpPort)
                        put("meshIp", p.meshIp)
                        put("lastSeenAt", p.lastSeenAt)
                    })
                }
            })
            put("groups", JSONArray().apply {
                bundle.groups.forEach { g ->
                    put(JSONObject().apply {
                        put("roomId", g.roomId)
                        put("name", g.name)
                        put("memberIds", JSONArray(g.memberIds))
                        put("createdAt", g.createdAt)
                    })
                }
            })
            put("messages", JSONArray().apply {
                bundle.messages.forEach { m ->
                    put(JSONObject().apply {
                        put("id", m.id)
                        put("peerId", m.peerId)
                        put("senderId", m.senderId)
                        put("senderName", m.senderName)
                        put("text", m.text)
                        put("timestamp", m.timestamp)
                        put("isFromMe", m.isFromMe)
                        put("delivered", m.delivered)
                        put("mediaType", m.mediaType.name)
                        put("mediaFileName", m.mediaFileName ?: "")
                        put("mediaMimeType", m.mediaMimeType ?: "")
                        put("mediaSizeBytes", m.mediaSizeBytes)
                        put("mediaDurationMs", m.mediaDurationMs)
                        put("replyToMessageId", m.replyToMessageId ?: "")
                        put("replyToSenderName", m.replyToSenderName ?: "")
                        put("replyToPreview", m.replyToPreview ?: "")
                        put("reactionsJson", LocalChatRepository.encodeReactionsJson(m.reactions))
                        put("isEdited", m.isEdited)
                    })
                }
            })
        }
        return root.toString()
    }

    private fun deserializeBundle(raw: String): EtherBackupBundle? {
        return runCatching {
            val root = JSONObject(raw)
            val peersArr = root.optJSONArray("peers") ?: JSONArray()
            val peers = buildList {
                for (i in 0 until peersArr.length()) {
                    val obj = peersArr.optJSONObject(i) ?: continue
                    val id = obj.optString("id")
                    if (id.isBlank()) continue
                    add(
                        PeerNode(
                            id = id,
                            displayName = obj.optString("displayName", "Узел"),
                            host = obj.optString("host", ""),
                            tcpPort = obj.optInt("tcpPort", 0),
                            udpPort = obj.optInt("udpPort", 0),
                            meshIp = obj.optString("meshIp", ""),
                            connectionState = PeerConnectionState.OFFLINE,
                            lastSeenAt = obj.optLong("lastSeenAt", System.currentTimeMillis())
                        )
                    )
                }
            }

            val groupsArr = root.optJSONArray("groups") ?: JSONArray()
            val groups = buildList {
                for (i in 0 until groupsArr.length()) {
                    val obj = groupsArr.optJSONObject(i) ?: continue
                    val roomId = obj.optString("roomId")
                    if (roomId.isBlank()) continue
                    val memArr = obj.optJSONArray("memberIds") ?: JSONArray()
                    val members = buildList {
                        for (j in 0 until memArr.length()) {
                            val m = memArr.optString(j)
                            if (m.isNotBlank()) add(m)
                        }
                    }
                    add(
                        GroupRoom(
                            roomId = roomId,
                            name = obj.optString("name", "Группа"),
                            memberIds = members,
                            createdAt = obj.optLong("createdAt", System.currentTimeMillis())
                        )
                    )
                }
            }

            val msgArr = root.optJSONArray("messages") ?: JSONArray()
            val messages = buildList {
                for (i in 0 until msgArr.length()) {
                    val obj = msgArr.optJSONObject(i) ?: continue
                    val id = obj.optString("id")
                    val peerId = obj.optString("peerId")
                    if (id.isBlank() || peerId.isBlank()) continue
                    val parsedType = runCatching {
                        MessageMediaType.valueOf(obj.optString("mediaType", "TEXT"))
                    }.getOrDefault(MessageMediaType.TEXT)
                    val mediaFile = obj.optString("mediaFileName").takeIf { it.isNotBlank() }
                    val rawText = obj.optString("text", "")
                    val fallbackText = if (parsedType != MessageMediaType.TEXT && rawText.isBlank()) {
                        mediaFile?.let { "📎 $it" } ?: "[${parsedType.name}]"
                    } else {
                        rawText
                    }
                    add(
                        ChatMessage(
                            id = id,
                            peerId = peerId,
                            senderId = obj.optString("senderId", peerId),
                            senderName = obj.optString("senderName", "Узел"),
                            text = fallbackText,
                            timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
                            isFromMe = obj.optBoolean("isFromMe", false),
                            delivered = obj.optBoolean("delivered", true),
                            mediaType = MessageMediaType.TEXT,
                            mediaMimeType = obj.optString("mediaMimeType").takeIf { it.isNotBlank() },
                            mediaFileName = mediaFile,
                            mediaSizeBytes = obj.optLong("mediaSizeBytes", 0L),
                            mediaDurationMs = obj.optLong("mediaDurationMs", 0L),
                            replyToMessageId = obj.optString("replyToMessageId").takeIf { it.isNotBlank() },
                            replyToSenderName = obj.optString("replyToSenderName").takeIf { it.isNotBlank() },
                            replyToPreview = obj.optString("replyToPreview").takeIf { it.isNotBlank() },
                            reactions = LocalChatRepository.decodeReactionsJson(obj.optString("reactionsJson", "")),
                            isEdited = obj.optBoolean("isEdited", false)
                        )
                    )
                }
            }

            EtherBackupBundle(
                exportedAt = root.optLong("exportedAt", System.currentTimeMillis()),
                nodeDisplayName = root.optString("nodeDisplayName", ""),
                peers = peers,
                groups = groups,
                messages = messages
            )
        }.getOrNull()
    }
}
