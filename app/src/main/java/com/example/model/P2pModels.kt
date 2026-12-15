package com.example.model

import com.example.p2p.NodeCodeCodec
import org.json.JSONArray
import org.json.JSONObject

enum class PeerConnectionState {
    DISCOVERED,
    CONNECTING,
    CONNECTED,
    OFFLINE
}

enum class MessageMediaType {
    TEXT,
    IMAGE,
    GIF,
    VIDEO,
    AUDIO,
    FILE
}

data class LocalNodeInfo(
    val nodeId: String = "",
    val displayName: String = "",
    val localIp: String = "0.0.0.0",
    val tcpPort: Int = 0,
    val udpPort: Int = 0,
    val isServerRunning: Boolean = false,
    val errorMessage: String? = null
) {
    val inviteCode: String
        get() = NodeCodeCodec.encode(localIp, tcpPort).ifEmpty { "—" }
}

data class WifiDirectPeer(
    val deviceAddress: String,
    val deviceName: String,
    val isConnected: Boolean = false,
    val isInvited: Boolean = false
)

data class MeshGossipEntry(
    val nodeId: String,
    val displayName: String,
    val meshIp: String,
    val hops: Int
)

data class PeerNode(
    val id: String,
    val displayName: String,
    val host: String,
    val tcpPort: Int,
    val udpPort: Int = 0,
    val meshIp: String = "",
    val hops: Int = 1,
    val viaNodeId: String? = null,
    val pingMs: Long? = null,
    val connectionState: PeerConnectionState = PeerConnectionState.DISCOVERED,
    val lastSeenAt: Long = System.currentTimeMillis(),
    val isTyping: Boolean = false,
    val unreadCount: Int = 0,
    val isE2eeActive: Boolean = false,
    val safetyFingerprint: String = ""
)

data class GroupRoom(
    val roomId: String,
    val name: String,
    val memberIds: List<String>,
    val createdAt: Long = System.currentTimeMillis(),
    val unreadCount: Int = 0
) {
    val conversationId: String
        get() = "$GROUP_CONVERSATION_PREFIX$roomId"

    companion object {
        const val GROUP_CONVERSATION_PREFIX = "group:"
        fun isGroupConversation(peerOrConvId: String): Boolean =
            peerOrConvId.startsWith(GROUP_CONVERSATION_PREFIX)

        fun extractRoomId(convId: String): String =
            convId.removePrefix(GROUP_CONVERSATION_PREFIX)
    }
}

data class ChatMessage(
    val id: String,
    val peerId: String,
    val senderId: String,
    val senderName: String,
    val text: String,
    val timestamp: Long,
    val isFromMe: Boolean,
    val delivered: Boolean = false,
    val mediaType: MessageMediaType = MessageMediaType.TEXT,
    val mediaLocalPath: String? = null,
    val mediaMimeType: String? = null,
    val mediaFileName: String? = null,
    val mediaSizeBytes: Long = 0L,
    val mediaDurationMs: Long = 0L,
    val replyToMessageId: String? = null,
    val replyToSenderName: String? = null,
    val replyToPreview: String? = null,
    val reactions: Map<String, List<String>> = emptyMap(),
    val isEdited: Boolean = false,
    val expiresAt: Long? = null
)

enum class AudioRouteMode {
    AUTO,
    EARPIECE,
    SPEAKER,
    BLUETOOTH
}

sealed class CallState {
    data object Idle : CallState()

    data class Outgoing(
        val callId: String,
        val peerId: String,
        val peerName: String,
        val peerHost: String,
        val isVideoCall: Boolean = false,
        val isE2eeEncrypted: Boolean = false
    ) : CallState()

    data class Incoming(
        val callId: String,
        val peerId: String,
        val peerName: String,
        val peerHost: String,
        val remoteUdpPort: Int,
        val isVideoCall: Boolean = false,
        val isE2eeEncrypted: Boolean = false
    ) : CallState()

    data class Connected(
        val callId: String,
        val peerId: String,
        val peerName: String,
        val peerHost: String,
        val remoteUdpPort: Int,
        val startedAtMillis: Long,
        val isVideoCall: Boolean = false,
        val isCameraOn: Boolean = false,
        val isMuted: Boolean = false,
        val isSpeakerOn: Boolean = false,
        val audioRoute: AudioRouteMode = AudioRouteMode.AUTO,
        val hasBluetoothHeadset: Boolean = false,
        val isNoiseSuppressionEnabled: Boolean = true,
        val isEchoCancelerEnabled: Boolean = true,
        val localAudioLevel: Float = 0f,
        val remoteAudioLevel: Float = 0f,
        val isE2eeEncrypted: Boolean = false
    ) : CallState()
}

sealed class P2pPacket {
    abstract fun toJsonString(): String

    data class Hello(
        val nodeId: String,
        val displayName: String,
        val tcpPort: Int,
        val udpPort: Int,
        val ecdhPubKey: String = ""
    ) : P2pPacket() {
        override fun toJsonString(): String = JSONObject().apply {
            put("type", TYPE_HELLO)
            put("nodeId", nodeId)
            put("displayName", displayName)
            put("tcpPort", tcpPort)
            put("udpPort", udpPort)
            if (ecdhPubKey.isNotBlank()) put("ecdhPubKey", ecdhPubKey)
        }.toString()
    }

    data class KeyExchange(
        val nodeId: String,
        val ecdhPubKey: String
    ) : P2pPacket() {
        override fun toJsonString(): String = JSONObject().apply {
            put("type", TYPE_KEY_EXCHANGE)
            put("nodeId", nodeId)
            put("ecdhPubKey", ecdhPubKey)
        }.toString()
    }

    data class EncryptedEnvelope(
        val senderId: String,
        val ciphertextB64: String
    ) : P2pPacket() {
        override fun toJsonString(): String = JSONObject().apply {
            put("type", TYPE_ENC)
            put("senderId", senderId)
            put("ciphertext", ciphertextB64)
        }.toString()
    }

    data class TextMessage(
        val messageId: String,
        val senderId: String,
        val senderName: String,
        val text: String,
        val timestamp: Long,
        val roomId: String = "",
        val replyToMessageId: String = "",
        val replyToSenderName: String = "",
        val replyToPreview: String = "",
        val ttlSeconds: Long = 0L
    ) : P2pPacket() {
        override fun toJsonString(): String = JSONObject().apply {
            put("type", TYPE_TEXT)
            put("messageId", messageId)
            put("senderId", senderId)
            put("senderName", senderName)
            put("text", text)
            put("timestamp", timestamp)
            if (roomId.isNotBlank()) put("roomId", roomId)
            if (replyToMessageId.isNotBlank()) put("replyToMessageId", replyToMessageId)
            if (replyToSenderName.isNotBlank()) put("replyToSenderName", replyToSenderName)
            if (replyToPreview.isNotBlank()) put("replyToPreview", replyToPreview)
            if (ttlSeconds > 0L) put("ttlSeconds", ttlSeconds)
        }.toString()
    }

    data class MediaInit(
        val messageId: String,
        val transferId: String,
        val senderId: String,
        val senderName: String,
        val mediaType: MessageMediaType,
        val mimeType: String,
        val fileName: String,
        val totalBytes: Long,
        val totalChunks: Int,
        val timestamp: Long,
        val caption: String = "",
        val durationMs: Long = 0L,
        val roomId: String = "",
        val replyToMessageId: String = "",
        val replyToSenderName: String = "",
        val replyToPreview: String = "",
        val ttlSeconds: Long = 0L
    ) : P2pPacket() {
        override fun toJsonString(): String = JSONObject().apply {
            put("type", TYPE_MEDIA_INIT)
            put("messageId", messageId)
            put("transferId", transferId)
            put("senderId", senderId)
            put("senderName", senderName)
            put("mediaType", mediaType.name)
            put("mimeType", mimeType)
            put("fileName", fileName)
            put("totalBytes", totalBytes)
            put("totalChunks", totalChunks)
            put("timestamp", timestamp)
            put("caption", caption)
            put("durationMs", durationMs)
            if (roomId.isNotBlank()) put("roomId", roomId)
            if (replyToMessageId.isNotBlank()) put("replyToMessageId", replyToMessageId)
            if (replyToSenderName.isNotBlank()) put("replyToSenderName", replyToSenderName)
            if (replyToPreview.isNotBlank()) put("replyToPreview", replyToPreview)
            if (ttlSeconds > 0L) put("ttlSeconds", ttlSeconds)
        }.toString()
    }

    data class MediaChunk(
        val transferId: String,
        val chunkIndex: Int,
        val dataBase64: String
    ) : P2pPacket() {
        override fun toJsonString(): String = JSONObject().apply {
            put("type", TYPE_MEDIA_CHUNK)
            put("transferId", transferId)
            put("chunkIndex", chunkIndex)
            put("dataBase64", dataBase64)
        }.toString()
    }

    data class GroupInvite(
        val roomId: String,
        val roomName: String,
        val memberIds: List<String>,
        val creatorId: String,
        val creatorName: String,
        val createdAt: Long
    ) : P2pPacket() {
        override fun toJsonString(): String = JSONObject().apply {
            put("type", TYPE_GROUP_INVITE)
            put("roomId", roomId)
            put("roomName", roomName)
            put("memberIds", JSONArray(memberIds))
            put("creatorId", creatorId)
            put("creatorName", creatorName)
            put("createdAt", createdAt)
        }.toString()
    }

    data class DeliveryAck(
        val messageId: String
    ) : P2pPacket() {
        override fun toJsonString(): String = JSONObject().apply {
            put("type", TYPE_ACK)
            put("messageId", messageId)
        }.toString()
    }

    data class Typing(
        val senderId: String,
        val isTyping: Boolean
    ) : P2pPacket() {
        override fun toJsonString(): String = JSONObject().apply {
            put("type", TYPE_TYPING)
            put("senderId", senderId)
            put("isTyping", isTyping)
        }.toString()
    }

    data class CallInvite(
        val callId: String,
        val callerId: String,
        val callerName: String,
        val udpPort: Int,
        val isVideo: Boolean = false,
        val ecdhPubKey: String = ""
    ) : P2pPacket() {
        override fun toJsonString(): String = JSONObject().apply {
            put("type", TYPE_CALL_INVITE)
            put("callId", callId)
            put("callerId", callerId)
            put("callerName", callerName)
            put("udpPort", udpPort)
            put("isVideo", isVideo)
            if (ecdhPubKey.isNotBlank()) put("ecdhPubKey", ecdhPubKey)
        }.toString()
    }

    data class CallAccept(
        val callId: String,
        val udpPort: Int,
        val isVideo: Boolean = false,
        val ecdhPubKey: String = ""
    ) : P2pPacket() {
        override fun toJsonString(): String = JSONObject().apply {
            put("type", TYPE_CALL_ACCEPT)
            put("callId", callId)
            put("udpPort", udpPort)
            put("isVideo", isVideo)
            if (ecdhPubKey.isNotBlank()) put("ecdhPubKey", ecdhPubKey)
        }.toString()
    }

    data class CallReject(
        val callId: String
    ) : P2pPacket() {
        override fun toJsonString(): String = JSONObject().apply {
            put("type", TYPE_CALL_REJECT)
            put("callId", callId)
        }.toString()
    }

    data class CallEnd(
        val callId: String
    ) : P2pPacket() {
        override fun toJsonString(): String = JSONObject().apply {
            put("type", TYPE_CALL_END)
            put("callId", callId)
        }.toString()
    }

    data class MeshGossip(
        val senderId: String,
        val entries: List<MeshGossipEntry>
    ) : P2pPacket() {
        override fun toJsonString(): String = JSONObject().apply {
            put("type", TYPE_MESH_GOSSIP)
            put("senderId", senderId)
            put("entries", JSONArray().apply {
                entries.forEach { entry ->
                    put(JSONObject().apply {
                        put("id", entry.nodeId)
                        put("name", entry.displayName)
                        put("meshIp", entry.meshIp)
                        put("hops", entry.hops)
                    })
                }
            })
        }.toString()
    }

    data class MeshRelay(
        val targetPeerId: String,
        val senderId: String,
        val ttl: Int,
        val innerPayload: String
    ) : P2pPacket() {
        override fun toJsonString(): String = JSONObject().apply {
            put("type", TYPE_MESH_RELAY)
            put("targetPeerId", targetPeerId)
            put("senderId", senderId)
            put("ttl", ttl)
            put("innerPayload", innerPayload)
        }.toString()
    }

    data class MessageReaction(
        val messageId: String,
        val senderId: String,
        val emoji: String,
        val added: Boolean,
        val roomId: String = ""
    ) : P2pPacket() {
        override fun toJsonString(): String = JSONObject().apply {
            put("type", TYPE_REACTION)
            put("messageId", messageId)
            put("senderId", senderId)
            put("emoji", emoji)
            put("added", added)
            if (roomId.isNotBlank()) put("roomId", roomId)
        }.toString()
    }

    data class MessageEdit(
        val messageId: String,
        val senderId: String,
        val newText: String,
        val roomId: String = ""
    ) : P2pPacket() {
        override fun toJsonString(): String = JSONObject().apply {
            put("type", TYPE_EDIT)
            put("messageId", messageId)
            put("senderId", senderId)
            put("newText", newText)
            if (roomId.isNotBlank()) put("roomId", roomId)
        }.toString()
    }

    data class MessageDelete(
        val messageId: String,
        val senderId: String,
        val roomId: String = ""
    ) : P2pPacket() {
        override fun toJsonString(): String = JSONObject().apply {
            put("type", TYPE_DELETE)
            put("messageId", messageId)
            put("senderId", senderId)
            if (roomId.isNotBlank()) put("roomId", roomId)
        }.toString()
    }

    data class DisappearingTimerUpdate(
        val senderId: String,
        val ttlSeconds: Long,
        val roomId: String = ""
    ) : P2pPacket() {
        override fun toJsonString(): String = JSONObject().apply {
            put("type", TYPE_TTL_UPDATE)
            put("senderId", senderId)
            put("ttlSeconds", ttlSeconds)
            if (roomId.isNotBlank()) put("roomId", roomId)
        }.toString()
    }

    data class Ping(
        val senderId: String,
        val sentAtMs: Long
    ) : P2pPacket() {
        override fun toJsonString(): String = JSONObject().apply {
            put("type", TYPE_PING)
            put("senderId", senderId)
            put("sentAtMs", sentAtMs)
        }.toString()
    }

    data class Pong(
        val senderId: String,
        val sentAtMs: Long
    ) : P2pPacket() {
        override fun toJsonString(): String = JSONObject().apply {
            put("type", TYPE_PONG)
            put("senderId", senderId)
            put("sentAtMs", sentAtMs)
        }.toString()
    }

    companion object {
        const val TYPE_HELLO = "HELLO"
        const val TYPE_KEY_EXCHANGE = "KEY_EXCHANGE"
        const val TYPE_ENC = "ENC"
        const val TYPE_TEXT = "TEXT"
        const val TYPE_MEDIA_INIT = "MEDIA_INIT"
        const val TYPE_MEDIA_CHUNK = "MEDIA_CHUNK"
        const val TYPE_GROUP_INVITE = "GROUP_INVITE"
        const val TYPE_ACK = "ACK"
        const val TYPE_TYPING = "TYPING"
        const val TYPE_CALL_INVITE = "CALL_INVITE"
        const val TYPE_CALL_ACCEPT = "CALL_ACCEPT"
        const val TYPE_CALL_REJECT = "CALL_REJECT"
        const val TYPE_CALL_END = "CALL_END"
        const val TYPE_MESH_GOSSIP = "MESH_GOSSIP"
        const val TYPE_MESH_RELAY = "MESH_RELAY"
        const val TYPE_REACTION = "REACTION"
        const val TYPE_EDIT = "EDIT"
        const val TYPE_DELETE = "DELETE"
        const val TYPE_TTL_UPDATE = "TTL_UPDATE"
        const val TYPE_PING = "PING"
        const val TYPE_PONG = "PONG"

        fun parse(raw: String): P2pPacket? {
            return runCatching {
                val json = JSONObject(raw)
                when (json.optString("type")) {
                    TYPE_HELLO -> Hello(
                        nodeId = json.getString("nodeId"),
                        displayName = json.getString("displayName"),
                        tcpPort = json.getInt("tcpPort"),
                        udpPort = json.optInt("udpPort", 0),
                        ecdhPubKey = json.optString("ecdhPubKey", "")
                    )
                    TYPE_KEY_EXCHANGE -> KeyExchange(
                        nodeId = json.getString("nodeId"),
                        ecdhPubKey = json.getString("ecdhPubKey")
                    )
                    TYPE_ENC -> EncryptedEnvelope(
                        senderId = json.getString("senderId"),
                        ciphertextB64 = json.getString("ciphertext")
                    )
                    TYPE_TEXT -> TextMessage(
                        messageId = json.getString("messageId"),
                        senderId = json.getString("senderId"),
                        senderName = json.optString("senderName", "Узел"),
                        text = json.getString("text"),
                        timestamp = json.optLong("timestamp", System.currentTimeMillis()),
                        roomId = json.optString("roomId", ""),
                        replyToMessageId = json.optString("replyToMessageId", ""),
                        replyToSenderName = json.optString("replyToSenderName", ""),
                        replyToPreview = json.optString("replyToPreview", ""),
                        ttlSeconds = json.optLong("ttlSeconds", 0L)
                    )
                    TYPE_MEDIA_INIT -> {
                        val parsedMedia = runCatching {
                            MessageMediaType.valueOf(json.optString("mediaType", "IMAGE"))
                        }.getOrDefault(MessageMediaType.FILE)
                        MediaInit(
                            messageId = json.getString("messageId"),
                            transferId = json.getString("transferId"),
                            senderId = json.getString("senderId"),
                            senderName = json.optString("senderName", "Узел"),
                            mediaType = parsedMedia,
                            mimeType = json.optString("mimeType", "application/octet-stream"),
                            fileName = json.optString("fileName", "file"),
                            totalBytes = json.optLong("totalBytes", 0L),
                            totalChunks = json.optInt("totalChunks", 0),
                            timestamp = json.optLong("timestamp", System.currentTimeMillis()),
                            caption = json.optString("caption", ""),
                            durationMs = json.optLong("durationMs", 0L),
                            roomId = json.optString("roomId", ""),
                            replyToMessageId = json.optString("replyToMessageId", ""),
                            replyToSenderName = json.optString("replyToSenderName", ""),
                            replyToPreview = json.optString("replyToPreview", ""),
                            ttlSeconds = json.optLong("ttlSeconds", 0L)
                        )
                    }
                    TYPE_MEDIA_CHUNK -> MediaChunk(
                        transferId = json.getString("transferId"),
                        chunkIndex = json.getInt("chunkIndex"),
                        dataBase64 = json.getString("dataBase64")
                    )
                    TYPE_GROUP_INVITE -> {
                        val arr = json.optJSONArray("memberIds") ?: JSONArray()
                        val members = buildList {
                            for (i in 0 until arr.length()) {
                                val m = arr.optString(i)
                                if (m.isNotBlank()) add(m)
                            }
                        }
                        GroupInvite(
                            roomId = json.getString("roomId"),
                            roomName = json.optString("roomName", "Группа"),
                            memberIds = members,
                            creatorId = json.getString("creatorId"),
                            creatorName = json.optString("creatorName", "Узел"),
                            createdAt = json.optLong("createdAt", System.currentTimeMillis())
                        )
                    }
                    TYPE_ACK -> DeliveryAck(
                        messageId = json.getString("messageId")
                    )
                    TYPE_TYPING -> Typing(
                        senderId = json.getString("senderId"),
                        isTyping = json.optBoolean("isTyping", false)
                    )
                    TYPE_CALL_INVITE -> CallInvite(
                        callId = json.getString("callId"),
                        callerId = json.getString("callerId"),
                        callerName = json.optString("callerName", "Узел"),
                        udpPort = json.getInt("udpPort"),
                        isVideo = json.optBoolean("isVideo", false),
                        ecdhPubKey = json.optString("ecdhPubKey", "")
                    )
                    TYPE_CALL_ACCEPT -> CallAccept(
                        callId = json.getString("callId"),
                        udpPort = json.getInt("udpPort"),
                        isVideo = json.optBoolean("isVideo", false),
                        ecdhPubKey = json.optString("ecdhPubKey", "")
                    )
                    TYPE_CALL_REJECT -> CallReject(
                        callId = json.getString("callId")
                    )
                    TYPE_CALL_END -> CallEnd(
                        callId = json.getString("callId")
                    )
                    TYPE_MESH_GOSSIP -> {
                        val arr = json.optJSONArray("entries") ?: JSONArray()
                        val list = buildList {
                            for (i in 0 until arr.length()) {
                                val obj = arr.optJSONObject(i) ?: continue
                                add(
                                    MeshGossipEntry(
                                        nodeId = obj.getString("id"),
                                        displayName = obj.optString("name", "Узел"),
                                        meshIp = obj.optString("meshIp", ""),
                                        hops = obj.optInt("hops", 1)
                                    )
                                )
                            }
                        }
                        MeshGossip(
                            senderId = json.getString("senderId"),
                            entries = list
                        )
                    }
                    TYPE_MESH_RELAY -> MeshRelay(
                        targetPeerId = json.getString("targetPeerId"),
                        senderId = json.getString("senderId"),
                        ttl = json.optInt("ttl", 3),
                        innerPayload = json.getString("innerPayload")
                    )
                    TYPE_REACTION -> MessageReaction(
                        messageId = json.getString("messageId"),
                        senderId = json.getString("senderId"),
                        emoji = json.getString("emoji"),
                        added = json.optBoolean("added", true),
                        roomId = json.optString("roomId", "")
                    )
                    TYPE_EDIT -> MessageEdit(
                        messageId = json.getString("messageId"),
                        senderId = json.getString("senderId"),
                        newText = json.getString("newText"),
                        roomId = json.optString("roomId", "")
                    )
                    TYPE_DELETE -> MessageDelete(
                        messageId = json.getString("messageId"),
                        senderId = json.getString("senderId"),
                        roomId = json.optString("roomId", "")
                    )
                    TYPE_TTL_UPDATE -> DisappearingTimerUpdate(
                        senderId = json.getString("senderId"),
                        ttlSeconds = json.optLong("ttlSeconds", 0L),
                        roomId = json.optString("roomId", "")
                    )
                    TYPE_PING -> Ping(
                        senderId = json.getString("senderId"),
                        sentAtMs = json.optLong("sentAtMs", System.currentTimeMillis())
                    )
                    TYPE_PONG -> Pong(
                        senderId = json.getString("senderId"),
                        sentAtMs = json.optLong("sentAtMs", 0L)
                    )
                    else -> null
                }
            }.getOrNull()
        }
    }
}
